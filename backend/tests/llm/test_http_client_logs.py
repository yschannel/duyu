"""HTTP 客户端（httpx / httpcore）自己的日志也不能带出上游字符串或原文。

上游可控的 reason phrase 会出现在 httpx 的 INFO 日志里；即使根日志开到 DEBUG 也不能泄露。
"""

import asyncio
import logging
from collections.abc import Callable
from datetime import UTC, datetime

import httpx
import pytest

from app.llm.cache import ResultCache
from app.llm.deepseek import DeepSeekProvider
from app.llm.errors import LlmError
from app.llm.gateway import LlmGateway
from app.llm.metering import TokenMeter
from app.llm.retry import RetryPolicy
from tests.llm.fakes import SleepRecorder, make_request

MARKER = "SOURCE_MARKER_5d1e"
OK = {
    "model": "deepseek-chat",
    "choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}],
    "usage": {"prompt_tokens": 1, "completion_tokens": 1},
}


def _ok() -> httpx.Response:
    return httpx.Response(200, json=OK, extensions={"reason_phrase": MARKER.encode()})


def _limited() -> httpx.Response:
    return httpx.Response(
        429, headers={"Retry-After": "1"}, extensions={"reason_phrase": MARKER.encode()}
    )


SCENARIOS: list[tuple[str, list[Callable[[], httpx.Response]], bool]] = [
    ("成功", [_ok], True),
    ("重试后成功", [_limited, _ok], True),
    ("重试耗尽失败", [_limited, _limited], False),
]


@pytest.mark.parametrize(
    ("responses", "succeeds"),
    [(r, s) for _, r, s in SCENARIOS],
    ids=[name for name, _, _ in SCENARIOS],
)
def test_no_logger_records_upstream_strings_or_source_text(
    responses: list[Callable[[], httpx.Response]],
    succeeds: bool,
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.DEBUG)  # 根日志全开，覆盖 httpx、httpcore 和 duyu.llm
    queue = list(responses)
    client = httpx.AsyncClient(transport=httpx.MockTransport(lambda _: queue.pop(0)()))
    provider = DeepSeekProvider(
        api_key="sk-test",
        base_url="https://api.example.test",
        client=client,
        now=lambda: datetime(2026, 11, 26, tzinfo=UTC),
    )
    gateway = LlmGateway(
        provider,
        cache=ResultCache(max_entries=4),
        meter=TokenMeter(),
        retry=RetryPolicy(max_attempts=2),
        timeout_seconds=1.0,
        sleep=SleepRecorder(),
    )

    async def run() -> None:
        try:
            if succeeds:
                await gateway.complete(make_request(MARKER))
            else:
                with pytest.raises(LlmError):
                    await gateway.complete(make_request(MARKER))
        finally:
            await gateway.aclose()

    asyncio.run(run())

    text = "\n".join(f"{r.name} {r.getMessage()} {r.args!r}" for r in caplog.records)
    assert MARKER not in text
    assert any(r.name == "duyu.llm" for r in caplog.records)  # 本方日志照常输出
    assert not any(r.name.startswith(("httpx", "httpcore")) for r in caplog.records)
