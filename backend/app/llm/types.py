"""网关的请求与结果类型。全部不可变，便于缓存和比较。

注意：这里没有 `confidence` 一类字段。ADR-0003 D8 规定只有进了 messages 的内容
才参与缓存键，网关只认渲染后的 messages 和采样参数。
"""

import math
from dataclasses import dataclass, field
from typing import Literal

Role = Literal["system", "user", "assistant"]

# 产品侧上限，不是供应商上限：Beta 0.1 的单段翻译和术语抽取远用不到这么多输出；
# 以后真需要更大值（或要限制 stop 长度）时在这里调整，并补对应用例。
MAX_OUTPUT_TOKENS = 65_536
MAX_STOP_SEQUENCES = 16


def _real(name: str, value: object, *, low: float, high: float, low_open: bool) -> float:
    """只接受 int/float（不含 bool），有限且在范围内；统一成 float，-0.0 归为 0.0。"""
    if isinstance(value, bool) or not isinstance(value, int | float):
        raise ValueError(f"{name} 必须是数字")
    number = float(value) + 0.0
    too_low = number <= low if low_open else number < low
    if not math.isfinite(number) or too_low or number > high:
        raise ValueError(f"{name} 超出范围")
    return number


def _positive_int(name: str, value: object, *, high: int) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or not 1 <= value <= high:
        raise ValueError(f"{name} 必须是 1–{high} 的整数")
    return value


def _stop_sequences(value: object) -> tuple[str, ...]:
    if not isinstance(value, tuple | list):
        raise ValueError("stop 必须是字符串序列")
    if len(value) > MAX_STOP_SEQUENCES:
        raise ValueError(f"stop 最多 {MAX_STOP_SEQUENCES} 条")
    if not all(isinstance(item, str) and item for item in value):
        raise ValueError("stop 每一条都必须是非空字符串")
    return tuple(value)


@dataclass(frozen=True, slots=True)
class Message:
    role: Role
    # 原文和模型输出不进 repr，防止被意外打进日志或异常信息
    content: str = field(repr=False)


@dataclass(frozen=True, slots=True)
class SamplingParams:
    """发给供应商的采样参数；全部参与缓存键。None 表示用供应商默认值。

    构造时校验并归一（整数转 float、-0.0 转 0.0、列表转元组），之后缓存键和
    发给上游的请求体读的是同一组字段，不会出现"键相同、请求不同"。
    """

    temperature: float = 0.0
    top_p: float | None = None
    max_tokens: int | None = None
    json_output: bool = False
    stop: tuple[str, ...] = ()

    def __post_init__(self) -> None:
        normalized: dict[str, object] = {
            "temperature": _real("temperature", self.temperature, low=0, high=2, low_open=False),
            "top_p": None
            if self.top_p is None
            else _real("top_p", self.top_p, low=0, high=1, low_open=True),
            "max_tokens": None
            if self.max_tokens is None
            else _positive_int("max_tokens", self.max_tokens, high=MAX_OUTPUT_TOKENS),
            "stop": _stop_sequences(self.stop),
        }
        if not isinstance(self.json_output, bool):
            raise ValueError("json_output 必须是布尔值")
        for name, value in normalized.items():
            object.__setattr__(self, name, value)

    def key_fields(self) -> dict[str, object]:
        """参与缓存键的全部字段（含未设置的），字段名固定。"""
        return {
            "temperature": self.temperature,
            "top_p": self.top_p,
            "max_tokens": self.max_tokens,
            "response_format": "json_object" if self.json_output else "text",
            "stop": list(self.stop),
        }


@dataclass(frozen=True, slots=True)
class LlmRequest:
    model_id: str
    messages: tuple[Message, ...]
    params: SamplingParams = SamplingParams()

    def __post_init__(self) -> None:
        if not self.model_id:
            raise ValueError("model_id 不能为空")
        if not self.messages:
            raise ValueError("messages 不能为空")


@dataclass(frozen=True, slots=True)
class Usage:
    input_tokens: int
    output_tokens: int

    def __add__(self, other: "Usage") -> "Usage":
        return Usage(
            input_tokens=self.input_tokens + other.input_tokens,
            output_tokens=self.output_tokens + other.output_tokens,
        )


ZERO_USAGE = Usage(input_tokens=0, output_tokens=0)


@dataclass(frozen=True, slots=True)
class Completion:
    """供应商适配器的一次成功产出。"""

    text: str = field(repr=False)
    finish_reason: str
    model_id: str
    usage: Usage


@dataclass(frozen=True, slots=True)
class LlmResult:
    """网关返回给业务代码的结果。

    `model_id` 是供应商实际返回的模型版本，用于"每条译文带模型 ID"。
    `cached=True` 时 `usage` 是当初那次上游调用的用量，本次没有消耗 token。
    """

    text: str = field(repr=False)
    finish_reason: str
    provider: str
    model_id: str
    usage: Usage
    cache_key: str
    cached: bool
