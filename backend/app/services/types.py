"""接口层与抽取、翻译实现之间的内部类型。

这里的偏移一律是 **Python 码点下标**；和线上 UTF-16 偏移的互转只在 `app/api/boundary.py` 做
（backend-api.md 第 0 节）。不带偏移的对象（义项、术语使用声明、课程上下文）直接复用契约模型。
mock 实现在 `app/mock/`；T-09 的真实实现经 `app/llm/gateway.py` 调模型，实现同样的协议。
"""

from collections.abc import Sequence
from dataclasses import dataclass
from typing import Protocol

from app.contract.common import Authority, CourseContext, SegmentRole, SuspectKind
from app.contract.extract import ExtractedSense
from app.contract.translate import TermUsage


@dataclass(frozen=True)
class SourceSegment:
    id: str
    text: str
    role: SegmentRole


@dataclass(frozen=True)
class FoundOccurrence:
    segment_id: str
    start: int
    end: int
    surface: str


@dataclass(frozen=True)
class FoundTerm:
    lemma: str
    occurrences: tuple[FoundOccurrence, ...]
    senses: tuple[ExtractedSense, ...]
    chosen_sense_index: int
    confidence: float


@dataclass(frozen=True)
class Extraction:
    terms: tuple[FoundTerm, ...]
    model_id: str
    prompt_version: str


@dataclass(frozen=True)
class SegmentBinding:
    """`translation` 为 None 只出现在评测里（术语没有指定译法，由模型自己选，再读回它的
    使用声明）；线上请求的绑定都带译法（backend-api.md 第 3 节），接口层不会产生 None。"""

    term_id: str
    source: str
    start: int
    end: int
    translation: str | None
    authority: Authority
    confidence: float


@dataclass(frozen=True)
class TranslateInput:
    id: str
    text: str
    role: SegmentRole
    bindings: tuple[SegmentBinding, ...]


@dataclass(frozen=True)
class Flag:
    """source_* 是原文里的码点下标，target_* 是译文 `SegmentTranslation.text` 里的码点下标。"""

    kind: SuspectKind
    source_start: int
    source_end: int
    target_start: int | None
    target_end: int | None
    detail: str
    alternatives: tuple[str, ...]


@dataclass(frozen=True)
class SegmentTranslation:
    text: str
    term_usage: tuple[TermUsage, ...]
    flags: tuple[Flag, ...]
    confidence: float
    model_id: str
    prompt_version: str
    input_tokens: int = 0
    output_tokens: int = 0
    cached: bool = False


class TermExtractor(Protocol):
    async def extract(
        self, course: CourseContext, segments: Sequence[SourceSegment]
    ) -> Extraction: ...


class Translator(Protocol):
    """每次只译一段（backend-api.md 第 3 节"模型调用粒度"）。失败时抛 `LlmError`。"""

    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation: ...
