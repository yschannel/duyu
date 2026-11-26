"""大模型网关：后端唯一的大模型调用入口（backend/AGENTS.md）。

统一负责：每次尝试的超时、重试（429 按 Retry-After，其他可重试错误指数退避，共用次数上限）、
进程内结果缓存（键见 `cache_key.py`）、token 计量、不含原文的调用日志。
业务代码只构造 `LlmRequest`（渲染好的 messages），不另拼缓存键、不碰供应商接口。
"""

import asyncio
import logging
import time
from collections.abc import Awaitable, Callable
from dataclasses import replace
from typing import Protocol

import httpx

from app.config import Settings
from app.llm.cache import ResultCache
from app.llm.cache_key import compute_cache_key
from app.llm.deepseek import DeepSeekProvider
from app.llm.errors import LlmError, LlmErrorCode, RateLimitedError, TransientError
from app.llm.metering import TokenMeter
from app.llm.retry import RetryPolicy
from app.llm.types import Completion, LlmRequest, LlmResult

logger = logging.getLogger("duyu.llm")

Sleep = Callable[[float], Awaitable[None]]


class LlmProvider(Protocol):
    name: str

    async def complete(self, request: LlmRequest) -> Completion: ...

    async def aclose(self) -> None: ...


class LlmGateway:
    def __init__(
        self,
        provider: LlmProvider,
        *,
        cache: ResultCache[LlmResult],
        meter: TokenMeter,
        retry: RetryPolicy,
        timeout_seconds: float,
        sleep: Sleep = asyncio.sleep,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._provider = provider
        self._cache = cache
        self.meter = meter
        self.retry = retry
        self.timeout_seconds = timeout_seconds
        self._sleep = sleep
        self._clock = clock

    @property
    def provider_name(self) -> str:
        return self._provider.name

    async def complete(self, request: LlmRequest) -> LlmResult:
        key = compute_cache_key(self._provider.name, request)
        started = self._clock()
        hit = self._cache.get(key)
        if hit is not None:
            result = replace(hit, cached=True)
            self._log_success(request, result, started, attempts=0)
            return result
        try:
            completion, attempts = await self._call_with_retry(request)
        except LlmError as exc:
            self._log_failure(request, key, started, exc.code)
            raise
        result = LlmResult(
            text=completion.text,
            finish_reason=completion.finish_reason,
            provider=self._provider.name,
            model_id=completion.model_id,
            usage=completion.usage,
            cache_key=key,
            cached=False,
        )
        self.meter.record(self._provider.name, completion.model_id, completion.usage)
        self._cache.put(key, result)
        self._log_success(request, result, started, attempts=attempts)
        return result

    async def aclose(self) -> None:
        await self._provider.aclose()

    async def _call_with_retry(self, request: LlmRequest) -> tuple[Completion, int]:
        max_attempts = self.retry.max_attempts
        for attempt in range(1, max_attempts + 1):
            retry_after: float | None = None
            try:
                async with asyncio.timeout(self.timeout_seconds):
                    return await self._provider.complete(request), attempt
            except TimeoutError:
                reason, code = "timeout", LlmErrorCode.UPSTREAM_UNAVAILABLE
                delay = self.retry.backoff(attempt)
            except TransientError as exc:
                reason, code = str(exc), LlmErrorCode.UPSTREAM_UNAVAILABLE
                delay = self.retry.backoff(attempt)
            except RateLimitedError as exc:
                reason, code = "HTTP 429", LlmErrorCode.RATE_LIMITED
                retry_after = exc.retry_after
                delay = self.retry.backoff(attempt) if retry_after is None else retry_after
                if delay > self.retry.max_delay:
                    raise LlmError(
                        code, f"上游要求等待 {delay:.0f} 秒，超过上限", retry_after=retry_after
                    ) from None
            if attempt == max_attempts:
                raise LlmError(
                    code, f"尝试 {attempt} 次后仍失败（{reason}）", retry_after=retry_after
                )
            logger.info(
                "llm_retry provider=%s attempt=%d reason=%s delay_s=%.1f",
                self._provider.name,
                attempt,
                reason,
                delay,
            )
            await self._sleep(delay)
        raise AssertionError("unreachable")

    def _log_success(
        self, request: LlmRequest, result: LlmResult, started: float, *, attempts: int
    ) -> None:
        # 日志只放本方掌握的值：请求的型号、长度、耗时、token 数。上游返回的任何字符串
        # （包括实际型号）都可能回显原文，一律不进日志；实际型号在结果里，供"可核查"。
        logger.info(
            "llm_call provider=%s model=%s served_model_differs=%s key=%s cached=%s "
            "attempts=%d message_chars=%s latency_ms=%d input_tokens=%d output_tokens=%d",
            result.provider,
            request.model_id,
            result.model_id != request.model_id,
            result.cache_key[:12],
            result.cached,
            attempts,
            [len(m.content) for m in request.messages],
            (self._clock() - started) * 1000,
            result.usage.input_tokens,
            result.usage.output_tokens,
        )

    def _log_failure(
        self, request: LlmRequest, key: str, started: float, code: LlmErrorCode
    ) -> None:
        logger.warning(
            "llm_error provider=%s model=%s key=%s code=%s message_chars=%s latency_ms=%d",
            self._provider.name,
            request.model_id,
            key[:12],
            code,
            [len(m.content) for m in request.messages],
            (self._clock() - started) * 1000,
        )


def create_gateway(settings: Settings) -> LlmGateway:
    """按配置组装 DeepSeek 网关。调用方负责在关闭时 `await gateway.aclose()`。"""
    if not settings.deepseek_api_key.get_secret_value():
        raise RuntimeError("未配置 DEEPSEEK_API_KEY")
    client = httpx.AsyncClient(timeout=httpx.Timeout(settings.llm_timeout_seconds))
    provider = DeepSeekProvider(
        api_key=settings.deepseek_api_key,
        base_url=settings.deepseek_base_url,
        client=client,
    )
    return LlmGateway(
        provider,
        cache=ResultCache(max_entries=settings.llm_cache_max_entries),
        meter=TokenMeter(),
        retry=RetryPolicy(max_attempts=settings.llm_max_retries + 1),
        timeout_seconds=settings.llm_timeout_seconds,
    )
