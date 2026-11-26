"""网关的请求与结果类型。全部不可变，便于缓存和比较。

注意：这里没有 `confidence` 一类字段。ADR-0003 D8 规定只有进了 messages 的内容
才参与缓存键，网关只认渲染后的 messages 和采样参数。
"""

from dataclasses import dataclass, field
from typing import Literal

Role = Literal["system", "user", "assistant"]


def _canonical_number(value: float | None) -> float | None:
    """0、0.0、-0.0 是同一个采样参数，统一成同一种表示再进缓存键。"""
    return None if value is None else float(value) + 0.0


@dataclass(frozen=True, slots=True)
class Message:
    role: Role
    # 原文和模型输出不进 repr，防止被意外打进日志或异常信息
    content: str = field(repr=False)


@dataclass(frozen=True, slots=True)
class SamplingParams:
    """发给供应商的采样参数；全部参与缓存键。None 表示用供应商默认值。"""

    temperature: float = 0.0
    top_p: float | None = None
    max_tokens: int | None = None
    json_output: bool = False
    stop: tuple[str, ...] = ()

    def key_fields(self) -> dict[str, object]:
        """参与缓存键的全部字段（含未设置的），字段名固定。"""
        return {
            "temperature": _canonical_number(self.temperature),
            "top_p": _canonical_number(self.top_p),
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
