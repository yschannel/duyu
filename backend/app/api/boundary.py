"""线上契约模型 ↔ 内部类型的转换：偏移在这里于 UTF-16 码元和码点下标之间互转。

偏移转换只调用 `app/text/offsets.py`（backend-api.md 第 0 节）。请求里的绑定偏移越界或落在
代理对中间时抛 `ApiError(BAD_REQUEST)`。
"""

from app.api.errors import ApiError
from app.contract.common import ErrorCode
from app.contract.extract import ExtractedTerm, ExtractRequest, ExtractResponse, Occurrence
from app.contract.translate import Binding, SegmentLine, SuspectFlag, TranslateSegment
from app.services.types import (
    Extraction,
    Flag,
    FoundTerm,
    SegmentBinding,
    SegmentTranslation,
    SourceSegment,
    TranslateInput,
)
from app.text.offsets import OffsetError, index_to_utf16, utf16_to_index


def extract_inputs(request: ExtractRequest) -> list[SourceSegment]:
    return [SourceSegment(id=s.id, text=s.text, role=s.role) for s in request.segments]


def _term_to_wire(term: FoundTerm, texts: dict[str, str]) -> ExtractedTerm:
    occurrences = []
    for occ in term.occurrences:
        text = texts[occ.segment_id]
        occurrences.append(
            Occurrence(
                segment_id=occ.segment_id,
                start=index_to_utf16(text, occ.start),
                end=index_to_utf16(text, occ.end),
                surface=occ.surface,
            )
        )
    return ExtractedTerm(
        lemma=term.lemma,
        occurrences=occurrences,
        senses=list(term.senses),
        chosen_sense_index=term.chosen_sense_index,
        confidence=term.confidence,
    )


def extraction_to_wire(extraction: Extraction, request: ExtractRequest) -> ExtractResponse:
    texts = {segment.id: segment.text for segment in request.segments}
    return ExtractResponse(
        terms=[_term_to_wire(term, texts) for term in extraction.terms],
        model_id=extraction.model_id,
        prompt_version=extraction.prompt_version,
    )


def _binding_from_wire(binding: Binding, text: str) -> SegmentBinding:
    try:
        start = utf16_to_index(text, binding.start)
        end = utf16_to_index(text, binding.end)
    except OffsetError as exc:
        raise ApiError(ErrorCode.BAD_REQUEST) from exc
    return SegmentBinding(
        term_id=binding.term_id,
        source=binding.source,
        start=start,
        end=end,
        translation=binding.translation,
        authority=binding.authority,
        confidence=binding.confidence,
    )


def translate_input(segment: TranslateSegment) -> TranslateInput:
    bindings = tuple(_binding_from_wire(b, segment.text) for b in segment.bindings)
    return TranslateInput(id=segment.id, text=segment.text, role=segment.role, bindings=bindings)


def _target_range(flag: Flag, target: str) -> tuple[int | None, int | None]:
    if flag.target_start is None or flag.target_end is None:
        return None, None
    return index_to_utf16(target, flag.target_start), index_to_utf16(target, flag.target_end)


def _flag_to_wire(flag: Flag, source: str, target: str) -> SuspectFlag:
    target_start, target_end = _target_range(flag, target)
    return SuspectFlag(
        kind=flag.kind,
        source_start=index_to_utf16(source, flag.source_start),
        source_end=index_to_utf16(source, flag.source_end),
        target_start=target_start,
        target_end=target_end,
        detail=flag.detail,
        alternatives=list(flag.alternatives),
    )


def segment_line(segment: TranslateInput, result: SegmentTranslation) -> SegmentLine:
    return SegmentLine(
        type="segment",
        segment_id=segment.id,
        text=result.text,
        term_usage=list(result.term_usage),
        flags=[_flag_to_wire(f, segment.text, result.text) for f in result.flags],
        confidence=result.confidence,
        model_id=result.model_id,
        prompt_version=result.prompt_version,
    )
