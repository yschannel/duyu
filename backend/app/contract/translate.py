"""POST /v1/translate 的请求与 NDJSON 流的每一行（backend-api.md 第 3 节）。"""

from typing import Annotated, Literal, Self

from pydantic import Field, TypeAdapter, model_validator

from app.contract.common import (
    Authority,
    Confidence,
    ContractModel,
    Count,
    CourseContext,
    ErrorCode,
    NonEmpty,
    Offset,
    SegmentRole,
    SuspectKind,
    Text,
)

MAX_TRANSLATE_SEGMENTS = 20


class Binding(ContractModel):
    term_id: NonEmpty
    source: NonEmpty
    start: Offset
    end: Offset
    translation: NonEmpty
    authority: Authority
    confidence: Confidence

    @model_validator(mode="after")
    def _start_before_end(self) -> Self:
        if self.start >= self.end:
            raise ValueError("start 必须小于 end")
        return self


class TranslateSegment(ContractModel):
    id: NonEmpty
    text: Text
    role: SegmentRole
    bindings: list[Binding]


class TranslateRequest(ContractModel):
    course: CourseContext
    target_lang: Literal["zh-CN"]
    segments: Annotated[
        list[TranslateSegment], Field(min_length=1, max_length=MAX_TRANSLATE_SEGMENTS)
    ]


class TermUsage(ContractModel):
    term_id: NonEmpty
    source: NonEmpty
    used_translation: Text
    matched: bool


class SuspectFlag(ContractModel):
    """source_* 指向段落原文，target_* 指向本行译文；两个 target 同时有值或同时为 null。"""

    kind: SuspectKind
    source_start: Offset
    source_end: Offset
    target_start: Offset | None
    target_end: Offset | None
    detail: Text
    alternatives: list[Text]

    @model_validator(mode="after")
    def _ranges_are_ordered(self) -> Self:
        if self.source_start > self.source_end:
            raise ValueError("source_start 不能大于 source_end")
        if self.target_start is None or self.target_end is None:
            if self.target_start != self.target_end:
                raise ValueError("target_start 与 target_end 必须同时有值或同时为 null")
        elif self.target_start > self.target_end:
            raise ValueError("target_start 不能大于 target_end")
        return self


class SegmentLine(ContractModel):
    type: Literal["segment"]
    segment_id: NonEmpty
    text: Text
    term_usage: list[TermUsage]
    flags: list[SuspectFlag]
    confidence: Confidence
    model_id: NonEmpty
    prompt_version: NonEmpty


SegmentErrorCode = Literal[
    ErrorCode.BAD_REQUEST,
    ErrorCode.RATE_LIMITED,
    ErrorCode.CONTENT_BLOCKED,
    ErrorCode.UPSTREAM_UNAVAILABLE,
]


class SegmentErrorLine(ContractModel):
    """某段失败，其余段落继续。流已经开始，RATE_LIMITED 在这里不带等待秒数。"""

    type: Literal["segment_error"]
    segment_id: NonEmpty
    code: SegmentErrorCode


class Usage(ContractModel):
    input_tokens: Count
    output_tokens: Count


class DoneLine(ContractModel):
    type: Literal["done"]
    usage: Usage
    cached_segments: Count


StreamLine = Annotated[SegmentLine | SegmentErrorLine | DoneLine, Field(discriminator="type")]
stream_line_adapter: TypeAdapter[SegmentLine | SegmentErrorLine | DoneLine] = TypeAdapter(
    StreamLine
)
