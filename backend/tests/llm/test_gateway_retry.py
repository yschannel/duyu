"""网关的超时与重试：429 按 Retry-After 退避，其他可重试错误有次数上限。"""

import asyncio

import pytest

from app.llm.errors import LlmError, LlmErrorCode, RateLimitedError, TransientError
from app.llm.retry import RetryPolicy
from tests.llm.fakes import (
    HANG,
    FakeProvider,
    SleepRecorder,
    make_completion,
    make_gateway,
    make_request,
)


def test_rate_limited_waits_for_retry_after_then_succeeds() -> None:
    provider = FakeProvider([RateLimitedError(retry_after=7.0), make_completion()])
    sleep = SleepRecorder()

    result = asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert result.text == "二叉堆"
    assert provider.calls == 2
    assert sleep.delays == [7.0]


def test_rate_limited_without_retry_after_uses_exponential_backoff() -> None:
    provider = FakeProvider(
        [RateLimitedError(retry_after=None), RateLimitedError(retry_after=None), make_completion()]
    )
    sleep = SleepRecorder()

    asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert sleep.delays == [1.0, 2.0]


def test_retry_after_zero_retries_without_waiting() -> None:
    provider = FakeProvider([RateLimitedError(retry_after=0.0), make_completion()])
    sleep = SleepRecorder()

    asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert provider.calls == 2
    assert sleep.delays == [0.0]


def test_mixed_429_and_transient_errors_share_one_cap() -> None:
    provider = FakeProvider(
        [RateLimitedError(retry_after=5.0), TransientError("503"), RateLimitedError(None)]
    )
    sleep = SleepRecorder()

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(make_gateway(provider, sleep=sleep, max_attempts=3).complete(make_request()))

    assert excinfo.value.code is LlmErrorCode.RATE_LIMITED  # 以最后一次的错误为准
    assert provider.calls == 3
    assert sleep.delays == [5.0, 2.0]


@pytest.mark.parametrize(
    ("script", "expected"),
    [
        ([RateLimitedError(retry_after=120.0)], 120.0),
        ([RateLimitedError(retry_after=3.0)] * 2, 3.0),
        ([RateLimitedError(retry_after=None)] * 2, None),
    ],
    ids=["超过上限", "次数用尽", "上游没给"],
)
def test_final_rate_limited_error_carries_retry_after(
    script: list[RateLimitedError], expected: float | None
) -> None:
    provider = FakeProvider(script)

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(make_gateway(provider, max_attempts=2).complete(make_request()))

    assert excinfo.value.code is LlmErrorCode.RATE_LIMITED
    assert excinfo.value.retry_after == expected


def test_external_cancellation_propagates_without_retry() -> None:
    provider = FakeProvider([HANG, make_completion()])
    gateway = make_gateway(provider, timeout_seconds=10.0)

    async def run() -> None:
        task = asyncio.create_task(gateway.complete(make_request()))
        await asyncio.sleep(0.05)
        task.cancel()
        await task

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(run())

    assert provider.calls == 1


def test_rate_limited_longer_than_max_delay_fails_without_waiting() -> None:
    provider = FakeProvider([RateLimitedError(retry_after=120.0), make_completion()])
    sleep = SleepRecorder()

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert excinfo.value.code is LlmErrorCode.RATE_LIMITED
    assert provider.calls == 1
    assert sleep.delays == []


def test_rate_limited_on_every_attempt_stops_at_cap() -> None:
    provider = FakeProvider([RateLimitedError(retry_after=1.0)] * 3)
    sleep = SleepRecorder()

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(make_gateway(provider, sleep=sleep, max_attempts=3).complete(make_request()))

    assert excinfo.value.code is LlmErrorCode.RATE_LIMITED
    assert provider.calls == 3
    assert sleep.delays == [1.0, 1.0]


def test_transient_errors_retry_with_backoff_until_success() -> None:
    provider = FakeProvider([TransientError("503"), TransientError("conn"), make_completion()])
    sleep = SleepRecorder()

    result = asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert result.text == "二叉堆"
    assert sleep.delays == [1.0, 2.0]


@pytest.mark.parametrize("max_attempts", [1, 2, 4])
def test_transient_errors_stop_at_attempt_cap(max_attempts: int) -> None:
    provider = FakeProvider([TransientError("503")] * max_attempts)
    sleep = SleepRecorder()
    gateway = make_gateway(provider, sleep=sleep, max_attempts=max_attempts)

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(gateway.complete(make_request()))

    assert excinfo.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE
    assert provider.calls == max_attempts
    assert len(sleep.delays) == max_attempts - 1


@pytest.mark.parametrize(
    "code",
    [LlmErrorCode.BAD_REQUEST, LlmErrorCode.CONTENT_BLOCKED, LlmErrorCode.UPSTREAM_UNAVAILABLE],
)
def test_non_retryable_errors_are_raised_immediately(code: LlmErrorCode) -> None:
    provider = FakeProvider([LlmError(code, "x"), make_completion()])
    sleep = SleepRecorder()

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(make_gateway(provider, sleep=sleep).complete(make_request()))

    assert excinfo.value.code is code
    assert provider.calls == 1
    assert sleep.delays == []


def test_timeout_is_retried_then_succeeds() -> None:
    provider = FakeProvider([HANG, make_completion()])

    result = asyncio.run(make_gateway(provider, timeout_seconds=0.05).complete(make_request()))

    assert result.text == "二叉堆"
    assert provider.calls == 2


def test_timeout_on_every_attempt_becomes_upstream_unavailable() -> None:
    provider = FakeProvider([HANG, HANG])

    with pytest.raises(LlmError) as excinfo:
        asyncio.run(
            make_gateway(provider, timeout_seconds=0.05, max_attempts=2).complete(make_request())
        )

    assert excinfo.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE
    assert provider.calls == 2


@pytest.mark.parametrize(
    ("attempt", "expected"),
    [(1, 1.0), (2, 2.0), (3, 4.0), (5, 16.0), (6, 30.0), (10, 30.0)],
)
def test_backoff_doubles_and_is_capped(attempt: int, expected: float) -> None:
    policy = RetryPolicy(max_attempts=10, base_delay=1.0, max_delay=30.0)

    assert policy.backoff(attempt) == expected


def test_policy_rejects_zero_attempts() -> None:
    with pytest.raises(ValueError):
        RetryPolicy(max_attempts=0)
