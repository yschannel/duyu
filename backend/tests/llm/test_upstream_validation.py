"""上游响应里的 model 和 usage 不可信：非法值必须拒绝，不能进日志、计量或缓存。"""

import asyncio
import logging
from datetime import UTC, datetime

import httpx
import pytest

from app.llm.cache import ResultCache
from app.llm.deepseek import DeepSeekProvider
from app.llm.errors import LlmError, LlmErrorCode
from app.llm.gateway import LlmGateway
from app.llm.metering import TokenMeter
from app.llm.retry import RetryPolicy
from app.llm.types import ZERO_USAGE, LlmResult
from tests.llm.fakes import SleepRecorder, make_request

MARKER = "SOURCE_MARKER_5d1e"


def _body(*, model: object = "deepseek-chat", prompt: object = 3, completion: object = 2) -> dict:
    return {
        "model": model,
        "choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}],
        "usage": {"prompt_tokens": prompt, "completion_tokens": completion},
    }


def _gateway(body: dict, cache: ResultCache[LlmResult], meter: TokenMeter) -> LlmGateway:
    client = httpx.AsyncClient(
        transport=httpx.MockTransport(lambda _: httpx.Response(200, json=body))
    )
    provider = DeepSeekProvider(
        api_key="sk-test",
        base_url="https://api.example.test",
        client=client,
        now=lambda: datetime(2026, 11, 26, tzinfo=UTC),
    )
    return LlmGateway(
        provider,
        cache=cache,
        meter=meter,
        retry=RetryPolicy(max_attempts=1),
        timeout_seconds=1.0,
        sleep=SleepRecorder(),
    )


INVALID_BODIES = [
    ("model 是对象", _body(model={"echo": MARKER})),
    ("model 是长句", _body(model=f"echo {MARKER} " * 10)),
    ("model 含空格", _body(model=f"x {MARKER}")),
    ("model 为空", _body(model="")),
    ("model 是数字", _body(model=7)),
    ("输入 token 为负", _body(prompt=-5)),
    ("输出 token 是小数", _body(completion=1.8)),
    ("token 是布尔", _body(prompt=True)),
    ("token 是字符串", _body(prompt="10")),
    ("token 为 null", _body(completion=None)),
]


@pytest.mark.parametrize("body", [b for _, b in INVALID_BODIES], ids=[i for i, _ in INVALID_BODIES])
def test_invalid_model_or_usage_is_rejected_and_not_recorded(
    body: dict, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG, logger="duyu.llm")
    cache: ResultCache[LlmResult] = ResultCache(max_entries=4)
    meter = TokenMeter()
    gateway = _gateway(body, cache, meter)

    async def run() -> None:
        try:
            with pytest.raises(LlmError) as excinfo:
                await gateway.complete(make_request(MARKER))
            assert excinfo.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE
        finally:
            await gateway.aclose()

    asyncio.run(run())

    assert len(cache) == 0
    assert meter.total == ZERO_USAGE
    assert MARKER not in "\n".join(r.getMessage() for r in caplog.records)


@pytest.mark.parametrize(
    "model_id", ["deepseek-chat", "deepseek-flash", "deepseek-v3.2-0601", "org/model:tag_1"]
)
def test_ordinary_model_ids_are_accepted(model_id: str) -> None:
    meter = TokenMeter()
    gateway = _gateway(_body(model=model_id, prompt=0), ResultCache(max_entries=4), meter)

    async def run() -> LlmResult:
        try:
            return await gateway.complete(make_request())
        finally:
            await gateway.aclose()

    result = asyncio.run(run())

    assert result.model_id == model_id
    assert meter.by_model() == {("deepseek", model_id): result.usage}
