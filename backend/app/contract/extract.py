"""POST /v1/terms/extract 的请求与响应（backend-api.md 第 2 节）。"""

from typing import Annotated, Literal, Self

from pydantic import Field, model_validator

from app.contract.common import (
    Authority,
    Confidence,
    ContractModel,
    Count,
    CourseContext,
    NonEmpty,
    Offset,
    SegmentRole,
    Text,
)

MAX_EXTRACT_SEGMENTS = 40


class ExtractSegment(ContractModel):
    id: NonEmpty
    text: Text
    role: SegmentRole


class ExtractRequest(ContractModel):
    """段落 ID 在一批里必须唯一：响应里的出现位置按 segment_id 对应原文，重复时偏移无法确定。"""

    course: CourseContext
    segments: Annotated[list[ExtractSegment], Field(min_length=1, max_length=MAX_EXTRACT_SEGMENTS)]

    @model_validator(mode="after")
    def _segment_ids_are_unique(self) -> Self:
        ids = [segment.id for segment in self.segments]
        if len(set(ids)) != len(ids):
            raise ValueError("同一批里段落 ID 重复")
        return self


class Occurrence(ContractModel):
    segment_id: NonEmpty
    start: Offset
    end: Offset
    surface: NonEmpty

    @model_validator(mode="after")
    def _start_before_end(self) -> Self:
        if self.start >= self.end:
            raise ValueError("start 必须小于 end")
        return self


class ExtractedSense(ContractModel):
    subject_tag: NonEmpty
    translation: NonEmpty
    gloss: Text
    authority: Literal[Authority.STANDARD, Authority.MODEL]


class ExtractedTerm(ContractModel):
    lemma: NonEmpty
    occurrences: Annotated[list[Occurrence], Field(min_length=1)]
    senses: Annotated[list[ExtractedSense], Field(min_length=1)]
    chosen_sense_index: Count
    confidence: Confidence

    @model_validator(mode="after")
    def _chosen_sense_exists(self) -> Self:
        if self.chosen_sense_index >= len(self.senses):
            raise ValueError("chosen_sense_index 超出 senses 范围")
        return self


class ExtractResponse(ContractModel):
    terms: list[ExtractedTerm]
    model_id: NonEmpty
    prompt_version: NonEmpty
