"""采样参数在构造时校验并归一：缓存键和发给上游的请求用的是同一组已校验的值。"""

import asyncio
import math

import pytest

from app.llm.deepseek import build_payload
from app.llm.types import SamplingParams
from tests.llm.fakes import FakeProvider, make_completion, make_gateway, make_request

INVALID: list[tuple[str, dict[str, object]]] = [
    ("temperature 布尔", {"temperature": True}),
    ("temperature 字符串", {"temperature": "1"}),
    ("temperature null", {"temperature": None}),
    ("temperature NaN", {"temperature": math.nan}),
    ("temperature 无穷", {"temperature": math.inf}),
    ("temperature 负数", {"temperature": -0.1}),
    ("temperature 超过 2", {"temperature": 2.1}),
    ("temperature 2**53", {"temperature": 2**53}),
    ("top_p 布尔", {"top_p": True}),
    ("top_p 字符串", {"top_p": "0.9"}),
    ("top_p 为 0", {"top_p": 0}),
    ("top_p 超过 1", {"top_p": 1.1}),
    ("top_p NaN", {"top_p": math.nan}),
    ("max_tokens 布尔", {"max_tokens": True}),
    ("max_tokens 小数", {"max_tokens": 1.5}),
    ("max_tokens 字符串", {"max_tokens": "10"}),
    ("max_tokens 为 0", {"max_tokens": 0}),
    ("max_tokens 过大", {"max_tokens": 65_537}),
    ("stop 是字符串", {"stop": "END"}),
    ("stop 含空串", {"stop": ("",)}),
    ("stop 含非字符串", {"stop": (1,)}),
    ("stop 超过 16 条", {"stop": ("x",) * 17}),
    ("json_output 是 1", {"json_output": 1}),
    ("json_output 是字符串", {"json_output": "yes"}),
]


@pytest.mark.parametrize("kwargs", [k for _, k in INVALID], ids=[i for i, _ in INVALID])
def test_invalid_params_are_rejected(kwargs: dict[str, object]) -> None:
    with pytest.raises(ValueError):
        SamplingParams(**kwargs)  # type: ignore[arg-type]


@pytest.mark.parametrize(
    ("kwargs", "field", "expected"),
    [
        ({"temperature": 1}, "temperature", 1.0),
        ({"temperature": -0.0}, "temperature", 0.0),
        ({"temperature": 2}, "temperature", 2.0),
        ({"top_p": 1}, "top_p", 1.0),
        ({"max_tokens": 65_536}, "max_tokens", 65_536),
        ({"stop": ["a", "b"]}, "stop", ("a", "b")),
    ],
    ids=["整数转浮点", "负零", "上界 2", "top_p 整数", "max_tokens 上界", "stop 列表转元组"],
)
def test_valid_params_are_normalized(
    kwargs: dict[str, object], field: str, expected: object
) -> None:
    value = getattr(SamplingParams(**kwargs), field)  # type: ignore[arg-type]

    assert value == expected
    assert type(value) is type(expected)
    assert not (isinstance(value, float) and math.copysign(1.0, value) < 0)


def test_payload_and_key_use_the_same_normalized_value() -> None:
    params = SamplingParams(temperature=1)

    assert type(build_payload(make_request(params=params))["temperature"]) is float
    assert (
        params.key_fields()["temperature"]
        == build_payload(make_request(params=params))["temperature"]
    )


def test_invalid_type_cannot_hit_cache_of_valid_request() -> None:
    provider = FakeProvider([make_completion()])
    gateway = make_gateway(provider)
    asyncio.run(gateway.complete(make_request(params=SamplingParams(temperature=1))))

    for bad in (True, "1"):
        with pytest.raises(ValueError):
            make_request(params=SamplingParams(temperature=bad))  # type: ignore[arg-type]

    assert provider.calls == 1
