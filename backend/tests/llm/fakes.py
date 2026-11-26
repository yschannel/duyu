"""网关测试用的假供应商、假睡眠和请求构造工具。"""

import asyncio
from collections.abc import Sequence

from app.llm.cache import ResultCache
from app.llm.gateway import LlmGateway
from app.llm.metering import TokenMeter
from app.llm.retry import RetryPolicy
from app.llm.types import Completion, LlmRequest, Message, SamplingParams, Usage

HANG = "hang"
"""脚本里放这个值，表示这次调用一直不返回，用来触发超时。"""

SOURCE_TEXT = "A binary heap is a complete binary tree that satisfies the heap order."


def make_request(
    text: str = SOURCE_TEXT,
    *,
    model_id: str = "fake-model",
    params: SamplingParams | None = None,
) -> LlmRequest:
    return LlmRequest(
        model_id=model_id,
        messages=(
            Message(role="system", content="translate"),
            Message(role="user", content=text),
        ),
        params=params or SamplingParams(),
    )


def make_completion(text: str = "二叉堆", *, input_tokens: int = 10) -> Completion:
    return Completion(
        text=text,
        finish_reason="stop",
        model_id="fake-model-0601",
        usage=Usage(input_tokens=input_tokens, output_tokens=4),
    )


class FakeProvider:
    """按脚本依次返回结果、抛出异常或挂起。"""

    name = "fake"

    def __init__(self, script: Sequence[Completion | BaseException | str]) -> None:
        self._script = list(script)
        self.calls = 0

    async def complete(self, request: LlmRequest) -> Completion:
        self.calls += 1
        item = self._script.pop(0)
        if isinstance(item, BaseException):
            raise item
        if item == HANG:
            await asyncio.sleep(5)
            raise AssertionError("超时没有生效")
        assert isinstance(item, Completion)
        return item

    async def aclose(self) -> None:
        return None


class SleepRecorder:
    """代替 asyncio.sleep：只记录等待时长，不真的等。"""

    def __init__(self) -> None:
        self.delays: list[float] = []

    async def __call__(self, delay: float) -> None:
        self.delays.append(delay)


def make_gateway(
    provider: FakeProvider,
    *,
    sleep: SleepRecorder | None = None,
    max_attempts: int = 3,
    timeout_seconds: float = 1.0,
    cache_entries: int = 16,
    meter: TokenMeter | None = None,
) -> LlmGateway:
    return LlmGateway(
        provider,
        cache=ResultCache(max_entries=cache_entries),
        meter=meter or TokenMeter(),
        retry=RetryPolicy(max_attempts=max_attempts, base_delay=1.0, max_delay=30.0),
        timeout_seconds=timeout_seconds,
        sleep=sleep or SleepRecorder(),
    )
