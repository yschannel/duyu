"""token 计量，以及日志不含用户原文。"""

import asyncio
import logging

import pytest

from app.llm.errors import LlmError, LlmErrorCode, TransientError
from app.llm.metering import TokenMeter
from app.llm.types import Usage
from tests.llm.fakes import FakeProvider, make_completion, make_gateway, make_request

SECRET_TEXT = "Unique learner sentence 7f3a that must never reach the logs."


def test_meter_accumulates_per_model_and_total() -> None:
    meter = TokenMeter()
    meter.record("deepseek", "m1", Usage(input_tokens=10, output_tokens=2))
    meter.record("deepseek", "m1", Usage(input_tokens=5, output_tokens=1))
    meter.record("deepseek", "m2", Usage(input_tokens=1, output_tokens=1))

    assert meter.total == Usage(input_tokens=16, output_tokens=4)
    assert meter.by_model() == {
        ("deepseek", "m1"): Usage(input_tokens=15, output_tokens=3),
        ("deepseek", "m2"): Usage(input_tokens=1, output_tokens=1),
    }


def test_gateway_records_usage_of_each_upstream_call() -> None:
    provider = FakeProvider([make_completion(input_tokens=10), make_completion(input_tokens=3)])
    meter = TokenMeter()
    gateway = make_gateway(provider, meter=meter)

    async def run() -> None:
        await gateway.complete(make_request("one"))
        await gateway.complete(make_request("two"))

    asyncio.run(run())

    assert meter.total == Usage(input_tokens=13, output_tokens=8)
    assert meter.by_model() == {("fake", "fake-model-0601"): meter.total}


def _all_log_text(caplog: pytest.LogCaptureFixture) -> str:
    return "\n".join(f"{r.getMessage()} {r.args!r} {r.__dict__!r}" for r in caplog.records)


def test_success_log_has_metrics_but_no_source_text(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG, logger="duyu.llm")
    provider = FakeProvider([make_completion("译文内容 9b2c")])
    gateway = make_gateway(provider)

    result = asyncio.run(gateway.complete(make_request(SECRET_TEXT)))
    asyncio.run(gateway.complete(make_request(SECRET_TEXT)))  # 命中缓存也记一条

    text = _all_log_text(caplog)
    assert SECRET_TEXT not in text
    assert "7f3a" not in text
    assert "9b2c" not in text  # 模型输出同样含用户内容
    assert result.cache_key[:12] in text
    assert "input_tokens=10" in text
    assert len(caplog.records) == 2


def test_failure_log_has_no_source_text(caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG, logger="duyu.llm")
    provider = FakeProvider([TransientError("503"), LlmError(LlmErrorCode.BAD_REQUEST, "bad")])
    gateway = make_gateway(provider)

    with pytest.raises(LlmError):
        asyncio.run(gateway.complete(make_request(SECRET_TEXT)))

    text = _all_log_text(caplog)
    assert "7f3a" not in text
    assert "BAD_REQUEST" in text
