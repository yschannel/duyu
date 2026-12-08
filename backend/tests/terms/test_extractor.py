"""经网关的术语抽取：先查种子词库（STANDARD），其余交给模型（MODEL）。"""

import asyncio
import json
import logging
from collections.abc import Sequence

import pytest

from app.contract.common import Authority, CourseContext, SegmentRole, Subject
from app.llm.errors import LlmError, LlmErrorCode
from app.llm.types import Completion, LlmRequest
from app.services.types import Extraction, FoundTerm, SourceSegment
from app.terms.extractor import (
    CHUNK_SIZE,
    SEED_CONFIDENCE,
    SPLIT_CONFIDENCE_CAP,
    LlmTermExtractor,
)
from app.translate.prompt import load_template
from tests.llm.fakes import FakeProvider, make_gateway
from tests.terms.helpers import (
    COURSE,
    UPSTREAM_MODEL,
    answer,
    completion,
    model_term,
    segment,
    small_lexicon,
)

MODEL = "deepseek-flash"
EMPTY = answer()


class RecordingProvider(FakeProvider):
    def __init__(self, script: Sequence[Completion | BaseException | str]) -> None:
        super().__init__(script)
        self.user_messages: list[str] = []
        self.message_counts: list[int] = []

    async def complete(self, request: LlmRequest) -> Completion:
        self.user_messages.append(request.messages[-1].content)
        self.message_counts.append(len(request.messages))
        return await super().complete(request)


def _extractor(provider: FakeProvider) -> LlmTermExtractor:
    return LlmTermExtractor(
        make_gateway(provider, max_attempts=1),
        lexicon=small_lexicon(),
        model_id=MODEL,
        template=load_template("extract.v1"),
    )


def _run(
    segments: list[SourceSegment],
    *answers: str,
    course: CourseContext = COURSE,
) -> tuple[Extraction, RecordingProvider]:
    provider = RecordingProvider([completion(a) for a in answers])
    result = asyncio.run(_extractor(provider).extract(course, segments))
    return result, provider


def _by_lemma(extraction: Extraction) -> dict[str, FoundTerm]:
    return {term.lemma: term for term in extraction.terms}


def test_seed_hits_are_standard_with_lexicon_sense() -> None:
    result, provider = _run([segment("A heap is a complete binary tree.")], EMPTY)
    terms = _by_lemma(result)
    assert list(terms) == ["heap", "complete binary tree"]
    heap = terms["heap"]
    assert [(s.subject_tag, s.translation, s.authority) for s in heap.senses] == [
        ("ds", "堆", Authority.STANDARD)
    ]
    assert (heap.chosen_sense_index, heap.confidence) == (0, SEED_CONFIDENCE)
    assert [(o.start, o.end, o.surface) for o in heap.occurrences] == [(2, 6, "heap")]
    assert (result.model_id, result.prompt_version) == (UPSTREAM_MODEL, "extract.v1")
    assert provider.calls == 1


def test_model_terms_are_model_authority_with_course_tag() -> None:
    text = "A splay tree supports amortized analysis. A splay tree is fast."
    reply = answer(
        model_term("splay tree", senses=[("伸展树", "自调整的二叉查找树")], confidence=0.7)
    )
    result, _ = _run([segment(text)], reply)
    splay = _by_lemma(result)["splay tree"]
    assert [(s.subject_tag, s.translation, s.authority) for s in splay.senses] == [
        ("ds", "伸展树", Authority.MODEL)
    ]
    assert splay.confidence == 0.7
    assert [(o.start, o.end) for o in splay.occurrences] == [(2, 12), (44, 54)]


def test_model_term_found_in_lexicon_becomes_standard() -> None:
    # 复数没收进别名，词库匹配不到；模型给的 lemma 按 lemmaKey 落在词库里
    text = "Two binary search trees"
    reply = answer(
        model_term("binary search trees", lemma="binary search tree", senses=[("二叉搜索树", "x")])
    )
    result, _ = _run([segment(text)], reply)
    term = _by_lemma(result)["binary search tree"]
    assert [(s.translation, s.authority) for s in term.senses] == [
        ("二叉查找树", Authority.STANDARD)
    ]
    assert term.confidence == SEED_CONFIDENCE


@pytest.mark.parametrize(
    "surface",
    ["O(n log n)", "n", "x+y", "log n", "T(n)", "x.left", "a-b"],
)
def test_formulas_and_variables_are_dropped(surface: str) -> None:
    text = f"The cost is {surface} here, a splay tree."
    reply = answer(model_term(surface), model_term("splay tree"))
    result, _ = _run([segment(text)], reply)
    assert list(_by_lemma(result)) == ["splay tree"]


def test_surface_not_in_text_and_unknown_segment_are_dropped() -> None:
    reply = answer(model_term("red-black tree"), model_term("splay tree", segment_id="nope"))
    result, _ = _run([segment("A splay tree.")], reply)
    assert result.terms == ()


def test_longer_model_term_containing_a_seed_hit_wins() -> None:
    reply = answer(model_term("binary heap"))
    result, _ = _run([segment("A binary heap keeps heap order.")], reply)
    terms = _by_lemma(result)
    assert [(o.start, o.end) for o in terms["binary heap"].occurrences] == [(2, 13)]
    assert terms["binary heap"].senses[0].authority is Authority.MODEL
    assert [(o.start, o.end) for o in terms["heap"].occurrences] == [(20, 24)]


def test_model_span_crossing_a_seed_hit_is_dropped() -> None:
    reply = answer(model_term("tree node"))
    result, _ = _run([segment("a complete binary tree node")], reply)
    assert [t.lemma for t in result.terms] == ["complete binary tree"]


def test_model_span_equal_to_a_seed_hit_keeps_the_seed_sense() -> None:
    reply = answer(model_term("heap", senses=[("堆积", "g")]))
    result, _ = _run([segment("A heap.")], reply)
    (term,) = result.terms
    assert [(s.translation, s.authority) for s in term.senses] == [("堆", Authority.STANDARD)]
    assert len(term.occurrences) == 1


def test_overlapping_model_terms_keep_the_first() -> None:
    reply = answer(model_term("splay tree"), model_term("tree rotation"))
    result, _ = _run([segment("a splay tree rotation")], reply)
    assert [t.lemma for t in result.terms] == ["splay tree"]


def test_same_term_across_segments_is_merged_and_split_choice_is_capped() -> None:
    segments = [segment("A splay tree.", "s1"), segment("Another splay tree.", "s2")]
    reply = answer(
        model_term("splay tree", segment_id="s1", senses=[("伸展树", "g")], confidence=0.9),
        model_term("splay tree", segment_id="s2", senses=[("展开树", "g")], confidence=0.9),
    )
    result, _ = _run(segments, reply)
    (term,) = result.terms
    assert [o.segment_id for o in term.occurrences] == ["s1", "s2"]
    assert [s.translation for s in term.senses] == ["伸展树", "展开树"]
    assert term.chosen_sense_index == 0
    assert term.confidence <= SPLIT_CONFIDENCE_CAP


def test_repairs_once_after_malformed_answer() -> None:
    result, provider = _run([segment("A splay tree.")], "oops", answer(model_term("splay tree")))
    assert [t.lemma for t in result.terms] == ["splay tree"]
    assert provider.calls == 2
    assert provider.message_counts == [2, 4], "修复调用带上第一次的对话和回答"


def test_two_malformed_answers_raise_upstream_unavailable() -> None:
    with pytest.raises(LlmError) as info:
        _run([segment("A splay tree.")], "oops", "still bad")
    assert info.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE


def test_invalid_answers_log_finish_reason_and_length_only(
    caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.WARNING)
    with pytest.raises(LlmError):
        _run([segment("A splay tree.")], '{"terms": [SECRETANSWER', '{"terms": [SECRETANSWER')
    assert "finish_reasons=['stop', 'stop']" in caplog.text
    assert "answer_chars=[23, 23]" in caplog.text
    assert "SECRETANSWER" not in caplog.text


def test_formula_and_code_segments_are_skipped() -> None:
    segments = [
        segment("heap.push(key)", "c1", SegmentRole.CODE),
        segment("key = heap[0]", "f1", SegmentRole.FORMULA),
    ]
    result, provider = _run(segments)
    assert result.terms == ()
    assert provider.calls == 0
    assert result.model_id == MODEL


def test_segments_are_sent_in_chunks_with_seed_terms_listed() -> None:
    segments = [segment(f"heap number {i}", f"s{i}") for i in range(CHUNK_SIZE + 2)]
    result, provider = _run(segments, EMPTY, EMPTY)
    assert provider.calls == 2
    first = json.loads(provider.user_messages[0])
    assert [s["id"] for s in first["segments"]] == [f"s{i}" for i in range(CHUNK_SIZE)]
    assert first["known_terms"] == ["heap"]
    assert first["course"]["course_name"] == "数据结构"
    assert len(result.terms[0].occurrences) == CHUNK_SIZE + 2


def test_non_cs_course_has_no_seed_and_general_tag() -> None:
    course = COURSE.model_copy(update={"subject": Subject.OTHER})
    reply = answer(model_term("heap"))
    result, _ = _run([segment("A heap.")], reply, course=course)
    (term,) = result.terms
    assert [(s.subject_tag, s.authority) for s in term.senses] == [("general", Authority.MODEL)]


def test_logs_do_not_contain_source_text(caplog: pytest.LogCaptureFixture) -> None:
    marker = "SOURCEMARKERzzq"
    caplog.set_level(logging.DEBUG)
    _run([segment(f"A heap and {marker} splay tree.")], answer(model_term("splay tree")))
    assert marker not in caplog.text
    assert "splay" not in caplog.text


def test_chunk_answer_cannot_claim_segments_of_another_chunk() -> None:
    segments = [segment(f"A quasar here {i}.", f"s{i}") for i in range(CHUNK_SIZE + 1)]
    last = f"s{CHUNK_SIZE}"
    first_chunk = answer(model_term("quasar", segment_id=last, senses=[("错的", "g")]))
    second_chunk = answer(model_term("quasar", segment_id=last, senses=[("对的", "g")]))
    result, _ = _run(segments, first_chunk, second_chunk)
    (term,) = result.terms
    assert [s.translation for s in term.senses] == ["对的"]
    assert [o.segment_id for o in term.occurrences] == [last]


def test_repaired_answer_is_also_limited_to_its_chunk() -> None:
    segments = [segment(f"A quasar here {i}.", f"s{i}") for i in range(CHUNK_SIZE + 1)]
    last = f"s{CHUNK_SIZE}"
    stray = answer(model_term("quasar", segment_id=last, senses=[("错的", "g")]))
    result, _ = _run(segments, "oops", stray, EMPTY)
    assert result.terms == ()


def test_different_served_models_are_counted_without_upstream_strings(
    caplog: pytest.LogCaptureFixture,
) -> None:
    # 上游回显的 model 恰好等于某段原文全文：日志只记模型种数，不记上游给的任何字符串
    caplog.set_level(logging.DEBUG)
    marker = "PrivateText42"
    segments = [segment(f"heap {i}", f"s{i}") for i in range(CHUNK_SIZE)]
    segments.append(segment(marker, f"s{CHUNK_SIZE}"))
    echoed = completion(EMPTY)
    echoed = Completion(echoed.text, echoed.finish_reason, marker, echoed.usage)
    provider = RecordingProvider([completion(EMPTY), echoed])
    result = asyncio.run(_extractor(provider).extract(COURSE, segments))
    assert result.model_id == UPSTREAM_MODEL
    assert "extract served_model_count=2" in caplog.text
    assert marker not in "\n".join(
        f"{r.getMessage()} {r.args!r} {r.__dict__!r}" for r in caplog.records
    )
