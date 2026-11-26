"""DeepSeek 适配器（OpenAI 兼容的 /chat/completions，非流式）。

只负责"一次 HTTP 调用 → Completion 或分类后的错误"；超时、重试、缓存、计量都在网关里。
错误消息里不放响应体：上游的错误信息可能回显请求内容。
"""

import logging
import re
from collections.abc import Callable
from datetime import UTC, datetime
from typing import Any

import httpx
from pydantic import SecretStr

from app.llm.errors import LlmError, LlmErrorCode, RateLimitedError, TransientError
from app.llm.retry import parse_retry_after
from app.llm.types import Completion, LlmRequest, Usage

_HTTP_CLIENT_LOGGERS = ("httpx", "httpcore")


def _silence_http_client_logs() -> None:
    """httpx 的 INFO 日志会原样带出上游可控的 reason phrase（可能回显原文），
    httpcore 的 DEBUG 日志会带出请求细节。把两者（含子 logger）压到 WARNING，
    即使根日志开到 DEBUG 也不会输出。本方需要的调用记录由 `duyu.llm` 输出。
    之后如果有人在日志配置里显式调低这两个 logger，`test_http_client_logs.py` 会失败。
    """
    for name in _HTTP_CLIENT_LOGGERS:
        logging.getLogger(name).setLevel(logging.WARNING)


_silence_http_client_logs()

_BAD_REQUEST_STATUSES = frozenset({400, 422})
_IDENTIFIER = re.compile(r"[A-Za-z0-9._:/-]{1,64}")


def _utc_now() -> datetime:
    return datetime.now(UTC)


class DeepSeekProvider:
    name = "deepseek"

    def __init__(
        self,
        *,
        api_key: str | SecretStr,
        base_url: str,
        client: httpx.AsyncClient,
        now: Callable[[], datetime] = _utc_now,
    ) -> None:
        self._api_key = api_key if isinstance(api_key, SecretStr) else SecretStr(api_key)
        self._url = base_url.rstrip("/") + "/chat/completions"
        self._client = client
        self._now = now

    def __repr__(self) -> str:
        return f"DeepSeekProvider(url={self._url!r})"

    async def complete(self, request: LlmRequest) -> Completion:
        headers = {"Authorization": f"Bearer {self._api_key.get_secret_value()}"}
        try:
            response = await self._client.post(
                self._url, json=build_payload(request), headers=headers
            )
        except httpx.TransportError as exc:
            raise TransientError(type(exc).__name__) from None
        self._raise_for_status(response)
        return parse_completion(response)

    async def aclose(self) -> None:
        await self._client.aclose()

    def _raise_for_status(self, response: httpx.Response) -> None:
        status = response.status_code
        if status < 400:
            return
        if status == 429:
            raise RateLimitedError(
                parse_retry_after(response.headers.get("Retry-After"), self._now())
            )
        if status >= 500 or status == 408:
            raise TransientError(f"HTTP {status}")
        if status in _BAD_REQUEST_STATUSES:
            raise LlmError(LlmErrorCode.BAD_REQUEST, f"上游拒绝请求（HTTP {status}）")
        # 401/402/403 等：服务端密钥或账户问题，用户无能为力，重试也没用
        raise LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, f"上游不可用（HTTP {status}）")


def build_payload(request: LlmRequest) -> dict[str, Any]:
    params = request.params
    payload: dict[str, Any] = {
        "model": request.model_id,
        "messages": [{"role": m.role, "content": m.content} for m in request.messages],
        "stream": False,
        "temperature": params.temperature,
    }
    if params.top_p is not None:
        payload["top_p"] = params.top_p
    if params.max_tokens is not None:
        payload["max_tokens"] = params.max_tokens
    if params.stop:
        payload["stop"] = list(params.stop)
    if params.json_output:
        payload["response_format"] = {"type": "json_object"}
    return payload


def parse_completion(response: httpx.Response) -> Completion:
    """解析并校验上游响应。model、finish_reason、usage 会进结果、计量和缓存，必须严格校验。"""
    try:
        body = response.json()
        choice = body["choices"][0]
        raw_finish = choice.get("finish_reason")
        finish_reason = _identifier("" if raw_finish is None else raw_finish, allow_empty=True)
        if finish_reason == "content_filter":
            raise LlmError(LlmErrorCode.CONTENT_BLOCKED, "上游内容审核拦截")
        text = choice["message"]["content"]
        if not isinstance(text, str):
            raise TypeError("content 不是字符串")
        usage = body["usage"]
        return Completion(
            text=text,
            finish_reason=finish_reason,
            model_id=_identifier(body["model"], allow_empty=False),
            usage=Usage(
                input_tokens=_token_count(usage["prompt_tokens"]),
                output_tokens=_token_count(usage["completion_tokens"]),
            ),
        )
    except (ValueError, KeyError, IndexError, TypeError, AttributeError):
        raise LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "上游响应格式无法解析") from None


def _identifier(value: object, *, allow_empty: bool) -> str:
    """模型 ID、结束原因这类短标识：只接受字母数字和 . _ : / -，最长 64 字符。"""
    if not isinstance(value, str):
        raise TypeError("标识不是字符串")
    if value == "" and allow_empty:
        return value
    if not _IDENTIFIER.fullmatch(value):
        raise ValueError("标识格式不合法")
    return value


def _token_count(value: object) -> int:
    # bool 是 int 的子类，要单独排除；小数、字符串、负数一律拒绝
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        raise ValueError("token 数不合法")
    return value
