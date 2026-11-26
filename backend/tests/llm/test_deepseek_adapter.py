"""DeepSeek 适配器：用 httpx.MockTransport 充当假供应商。"""

import asyncio
import json
from collections.abc import Callable
from datetime import UTC, datetime

import httpx
import pytest

from app.llm.deepseek import DeepSeekProvider
from app.llm.errors import LlmError, LlmErrorCode, RateLimitedError, TransientError
from app.llm.types import Completion, SamplingParams, Usage
from tests.llm.fakes import make_request

API_KEY = "sk-test-not-a-real-key"
NOW = datetime(2026, 11, 26, 8, 0, 0, tzinfo=UTC)
OK_BODY = {
    "model": "deepseek-chat-0601",
    "choices": [{"message": {"role": "assistant", "content": "二叉堆"}, "finish_reason": "stop"}],
    "usage": {"prompt_tokens": 21, "completion_tokens": 5, "total_tokens": 26},
}

Handler = Callable[[httpx.Request], httpx.Response]


def _provider(handler: Handler) -> DeepSeekProvider:
    client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    return DeepSeekProvider(
        api_key=API_KEY, base_url="https://api.example.test", client=client, now=lambda: NOW
    )


def _call(handler: Handler, params: SamplingParams | None = None) -> Completion:
    async def run() -> Completion:
        provider = _provider(handler)
        try:
            return await provider.complete(make_request("hello", params=params))
        finally:
            await provider.aclose()

    return asyncio.run(run())


def test_request_is_openai_compatible_and_response_is_mapped() -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=OK_BODY)

    params = SamplingParams(temperature=0.3, top_p=0.9, max_tokens=256, stop=("END",))
    completion = _call(handler, params)

    assert completion == Completion(
        text="二叉堆",
        finish_reason="stop",
        model_id="deepseek-chat-0601",
        usage=Usage(input_tokens=21, output_tokens=5),
    )
    request = seen[0]
    assert str(request.url) == "https://api.example.test/chat/completions"
    assert request.headers["Authorization"] == f"Bearer {API_KEY}"
    assert json.loads(request.content) == {
        "model": "fake-model",
        "messages": [
            {"role": "system", "content": "translate"},
            {"role": "user", "content": "hello"},
        ],
        "stream": False,
        "temperature": 0.3,
        "top_p": 0.9,
        "max_tokens": 256,
        "stop": ["END"],
    }


def test_json_output_sets_response_format_and_omits_unset_params() -> None:
    bodies: list[dict[str, object]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        bodies.append(json.loads(request.content))
        return httpx.Response(200, json=OK_BODY)

    _call(handler, SamplingParams(json_output=True))

    assert bodies[0]["response_format"] == {"type": "json_object"}
    assert "top_p" not in bodies[0]
    assert "max_tokens" not in bodies[0]
    assert "stop" not in bodies[0]


@pytest.mark.parametrize(
    ("header", "expected"),
    [
        ({"Retry-After": "7"}, 7.0),
        ({"Retry-After": "Thu, 26 Nov 2026 08:00:12 GMT"}, 12.0),
        ({"Retry-After": "Thu, 26 Nov 2026 07:59:00 GMT"}, 0.0),
        ({"Retry-After": "Thu Nov 26 08:00:12 2026"}, 12.0),
        ({"Retry-After": "Sun Nov  6 08:49:37 1994"}, 0.0),
        ({"Retry-After": "0"}, 0.0),
        ({"Retry-After": "000001"}, 1.0),
        ({"Retry-After": "000000"}, 0.0),
        ({"Retry-After": "000030"}, 30.0),
        ({"Retry-After": "0000086401"}, 86_400.0),
        ({"Retry-After": "soon"}, None),
        ({"Retry-After": "-3"}, None),
        ({"Retry-After": "9" * 400}, 86_400.0),
        ({"Retry-After": "Fri, 31 Dec 9999 23:59:59 GMT"}, 86_400.0),
        ({}, None),
    ],
    ids=[
        "秒数",
        "HTTP 日期",
        "已过去的日期",
        "asctime 无时区",
        "asctime 已过去",
        "零秒",
        "前导零 1",
        "全零",
        "前导零 30",
        "前导零超过一天",
        "无法解析",
        "负数",
        "超长数字封顶一天",
        "极远日期封顶一天",
        "没有该头",
    ],
)
def test_429_raises_rate_limited_with_parsed_retry_after(
    header: dict[str, str], expected: float | None
) -> None:
    with pytest.raises(RateLimitedError) as excinfo:
        _call(lambda _: httpx.Response(429, headers=header))

    assert excinfo.value.retry_after == expected


@pytest.mark.parametrize("status", [500, 502, 503, 504])
def test_server_errors_are_transient(status: int) -> None:
    with pytest.raises(TransientError):
        _call(lambda _: httpx.Response(status))


@pytest.mark.parametrize(
    "exc",
    [httpx.ReadTimeout("t"), httpx.ConnectTimeout("t"), httpx.ConnectError("c")],
    ids=["读超时", "连接超时", "连接失败"],
)
def test_network_failures_are_transient(exc: Exception) -> None:
    def handler(_: httpx.Request) -> httpx.Response:
        raise exc

    with pytest.raises(TransientError):
        _call(handler)


@pytest.mark.parametrize(
    ("status", "code"),
    [
        (400, LlmErrorCode.BAD_REQUEST),
        (422, LlmErrorCode.BAD_REQUEST),
        (401, LlmErrorCode.UPSTREAM_UNAVAILABLE),
        (402, LlmErrorCode.UPSTREAM_UNAVAILABLE),
        (403, LlmErrorCode.UPSTREAM_UNAVAILABLE),
    ],
)
def test_client_errors_are_not_retryable(status: int, code: LlmErrorCode) -> None:
    with pytest.raises(LlmError) as excinfo:
        _call(lambda _: httpx.Response(status, json={"error": {"message": API_KEY}}))

    assert excinfo.value.code is code
    assert API_KEY not in str(excinfo.value)


def test_content_filter_becomes_content_blocked() -> None:
    body = {
        **OK_BODY,
        "choices": [{"message": {"content": ""}, "finish_reason": "content_filter"}],
    }

    with pytest.raises(LlmError) as excinfo:
        _call(lambda _: httpx.Response(200, json=body))

    assert excinfo.value.code is LlmErrorCode.CONTENT_BLOCKED


@pytest.mark.parametrize(
    "body",
    [{}, {"choices": []}, {"choices": [{"message": {}}], "usage": {}}, "not json"],
    ids=["空对象", "空 choices", "缺字段", "非 JSON"],
)
def test_malformed_response_is_upstream_unavailable(body: object) -> None:
    def handler(_: httpx.Request) -> httpx.Response:
        if isinstance(body, str):
            return httpx.Response(200, text=body)
        return httpx.Response(200, json=body)

    with pytest.raises(LlmError) as excinfo:
        _call(handler)

    assert excinfo.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE


def test_api_key_is_not_in_repr() -> None:
    provider = _provider(lambda _: httpx.Response(200, json=OK_BODY))

    assert API_KEY not in repr(provider)
    asyncio.run(provider.aclose())
