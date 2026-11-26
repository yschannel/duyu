"""网关结果缓存：进程内 LRU，只缓存成功结果，命中不计 token。"""

import asyncio

import pytest

from app.llm.cache import ResultCache
from app.llm.errors import LlmError, LlmErrorCode, TransientError
from app.llm.metering import TokenMeter
from app.llm.types import SamplingParams
from tests.llm.fakes import FakeProvider, make_completion, make_gateway, make_request


async def _twice(gateway, first, second):  # noqa: ANN001, ANN202
    return await gateway.complete(first), await gateway.complete(second)


def test_identical_request_hits_cache_without_calling_provider() -> None:
    provider = FakeProvider([make_completion()])
    meter = TokenMeter()
    gateway = make_gateway(provider, meter=meter)

    first, second = asyncio.run(_twice(gateway, make_request(), make_request()))

    assert provider.calls == 1
    assert first.cached is False
    assert second.cached is True
    assert second.text == first.text
    assert second.cache_key == first.cache_key
    assert second.usage == first.usage  # 返回原调用的用量，供统计
    assert meter.total.input_tokens == 10  # 命中不重复计量


def test_changing_sampling_params_misses_cache() -> None:
    provider = FakeProvider([make_completion("a"), make_completion("b")])
    gateway = make_gateway(provider)

    first, second = asyncio.run(
        _twice(gateway, make_request(), make_request(params=SamplingParams(temperature=0.5)))
    )

    assert provider.calls == 2
    assert (first.text, second.text) == ("a", "b")
    assert second.cached is False


def test_changing_source_text_misses_cache() -> None:
    provider = FakeProvider([make_completion("a"), make_completion("b")])
    gateway = make_gateway(provider)

    asyncio.run(_twice(gateway, make_request("one"), make_request("two")))

    assert provider.calls == 2


def test_failures_are_not_cached() -> None:
    provider = FakeProvider([LlmError(LlmErrorCode.CONTENT_BLOCKED, "blocked"), make_completion()])
    gateway = make_gateway(provider)

    async def run() -> str:
        with pytest.raises(LlmError):
            await gateway.complete(make_request())
        return (await gateway.complete(make_request())).text

    assert asyncio.run(run()) == "二叉堆"
    assert provider.calls == 2


def test_exhausted_retries_are_not_cached() -> None:
    provider = FakeProvider([TransientError("x"), make_completion()])
    gateway = make_gateway(provider, max_attempts=1)

    async def run() -> bool:
        with pytest.raises(LlmError):
            await gateway.complete(make_request())
        return (await gateway.complete(make_request())).cached

    assert asyncio.run(run()) is False
    assert provider.calls == 2


def test_cache_evicts_least_recently_used() -> None:
    cache: ResultCache[str] = ResultCache(max_entries=2)
    cache.put("a", "A")
    cache.put("b", "B")
    assert cache.get("a") == "A"  # a 变为最近使用

    cache.put("c", "C")

    assert cache.get("b") is None
    assert cache.get("a") == "A"
    assert cache.get("c") == "C"
    assert len(cache) == 2


def test_cache_rejects_non_positive_size() -> None:
    with pytest.raises(ValueError):
        ResultCache(max_entries=0)


def test_cache_is_per_process_instance() -> None:
    # 新建网关（等同于重启）不会带上旧缓存
    first = make_gateway(FakeProvider([make_completion()]))
    asyncio.run(first.complete(make_request()))
    provider = FakeProvider([make_completion()])

    result = asyncio.run(make_gateway(provider).complete(make_request()))

    assert result.cached is False
    assert provider.calls == 1
