"""模型回答的解析与术语核对：matched 由服务端按译文判断，不只信模型自己的声明。"""

import pytest

from app.contract.common import SuspectKind
from app.translate.check import check_terms, mismatch_flags
from app.translate.output import ModelAnswer, parse_answer
from tests.translate.helpers import answer, binding, segment


@pytest.mark.parametrize(
    "raw",
    [
        "not json",
        "[]",
        '{"terms": []}',
        '{"translation": "", "terms": []}',
        '{"translation": 3, "terms": []}',
        '{"translation": "译文", "terms": {}}',
        '{"translation": "译文", "terms": [{"n": "1", "used_translation": "x"}]}',
        '{"translation": "译文", "terms": [{"n": true, "used_translation": "x"}]}',
        '{"translation": "译文", "terms": [{"n": 1, "used_translation": 2}]}',
        '{"translation": "译文", "terms": ["x"]}',
        '{"translation": "\\ud800", "terms": []}',
    ],
    ids=[
        "not-json",
        "array",
        "no-translation",
        "empty-translation",
        "translation-not-str",
        "terms-not-list",
        "n-str",
        "n-bool",
        "used-not-str",
        "term-not-object",
        "lone-surrogate",
    ],
)
def test_invalid_answers_rejected(raw: str) -> None:
    assert parse_answer(raw) is None


def test_answer_parsed_and_stripped() -> None:
    raw = answer(" 二叉堆是一棵完全二叉树。 ", " 二叉堆 ", "完全二叉树")
    assert parse_answer(raw) == ModelAnswer(
        translation="二叉堆是一棵完全二叉树。", used={1: "二叉堆", 2: "完全二叉树"}
    )


def test_answer_tolerates_code_fence() -> None:
    raw = "```json\n" + answer("译文") + "\n```"
    assert parse_answer(raw) == ModelAnswer(translation="译文", used={})


B1 = binding("binary heap", "二叉堆")
B2 = binding("complete binary tree", "完全二叉树")


@pytest.mark.parametrize(
    ("translation", "used", "want_matched", "want_used"),
    [
        (
            "二叉堆是一棵完全二叉树。",
            ("二叉堆", "完全二叉树"),
            [True, True],
            ["二叉堆", "完全二叉树"],
        ),
        # 模型声明用了指定译法，但译文里没有：按译文判为未匹配
        ("二元堆是一棵完全二叉树。", ("二叉堆", "完全二叉树"), [False, True], ["", "完全二叉树"]),
        # 声明的另一种译法确实出现在译文里：照实记录
        (
            "二元堆是一棵完全二叉树。",
            ("二元堆", "完全二叉树"),
            [False, True],
            ["二元堆", "完全二叉树"],
        ),
        # 模型漏了声明，但译文用了指定译法：按译文判为匹配
        ("二叉堆是一棵完全二叉树。", (), [True, True], ["二叉堆", "完全二叉树"]),
    ],
    ids=["all-matched", "declared-but-absent", "other-translation", "undeclared-but-present"],
)
def test_bound_terms_checked_against_text(
    translation: str, used: tuple[str, ...], want_matched: list[bool], want_used: list[str]
) -> None:
    seg = segment(B1, B2)
    result = check_terms(seg.bindings, ModelAnswer(translation, dict(enumerate(used, 1))))
    assert [u.matched for u in result.usage] == want_matched
    assert [u.used_translation for u in result.usage] == want_used
    assert [u.term_id for u in result.usage] == [B1.term_id, B2.term_id]
    assert [u.source for u in result.usage] == [B1.source, B2.source]
    assert result.unmatched == tuple(i for i, ok in enumerate(want_matched) if not ok)


def test_repeated_term_needs_one_occurrence_each() -> None:
    text = "A heap is a tree; every heap has a root."
    seg = segment(
        binding("heap", "堆", text=text),
        binding("heap", "堆", text=text, occurrence=1),
        text=text,
    )
    # 只出现一次时分不清是哪一处没译对：同一译法的绑定全部判为未匹配，疑点不会指错位置
    once = check_terms(seg.bindings, ModelAnswer("堆是一棵树；每个都有根。", {}))
    assert [u.matched for u in once.usage] == [False, False]
    assert once.unmatched == (0, 1)
    twice = check_terms(seg.bindings, ModelAnswer("堆是一棵树；每个堆都有根。", {}))
    assert [u.matched for u in twice.usage] == [True, True]


@pytest.mark.parametrize(
    ("translation", "want_matched"),
    [
        # Codex 第 1 轮阻塞①：「堆」只出现在「二叉堆」里，不能算 heap 用上了
        ("二叉堆和堡垒", [True, False]),
        ("二叉堆和堆", [True, True]),
        ("堆和二叉堆", [True, True]),
        ("二叉堆和二叉堆", [True, False]),
    ],
    ids=["inside-longer-only", "standalone", "standalone-first", "longer-twice"],
)
def test_shorter_translation_inside_longer_does_not_count(
    translation: str, want_matched: list[bool]
) -> None:
    text = "binary heap and heap"
    seg = segment(
        binding("binary heap", "二叉堆", text=text),
        binding("heap", "堆", text=text, occurrence=1),
        text=text,
    )
    result = check_terms(seg.bindings, ModelAnswer(translation, {}))
    assert [u.matched for u in result.usage] == want_matched


@pytest.mark.parametrize(
    ("declared", "translation", "want_used", "want_matched"),
    [
        ("二叉堆", "二叉堆是一棵完全二叉树。", "二叉堆", True),
        ("二元堆", "二叉堆是一棵完全二叉树。", "", False),
        ("", "二叉堆是一棵完全二叉树。", "", False),
    ],
    ids=["declared-present", "declared-absent", "not-declared"],
)
def test_unbound_term_reports_declared_translation(
    declared: str, translation: str, want_used: str, want_matched: bool
) -> None:
    unbound = binding("binary heap", None)
    result = check_terms((unbound,), ModelAnswer(translation, {1: declared}))
    assert result.usage[0].used_translation == want_used
    assert result.usage[0].matched is want_matched
    # 没有指定译法的术语不触发修复
    assert result.unmatched == ()


def test_mismatch_flags_point_at_source_and_declared_target() -> None:
    seg = segment(B1, B2)
    text = "二元堆是一棵完全的二叉树。"
    result = check_terms(seg.bindings, ModelAnswer(text, {1: "二元堆"}))
    flags = mismatch_flags(seg.bindings, result, text)
    assert [f.kind for f in flags] == [SuspectKind.TERM_MISMATCH, SuspectKind.TERM_MISMATCH]
    first, second = flags
    assert (first.source_start, first.source_end) == (B1.start, B1.end)
    assert (first.target_start, first.target_end) == (0, 3)
    assert first.alternatives == ("二叉堆",)
    assert "二叉堆" in first.detail
    assert (second.source_start, second.source_end) == (B2.start, B2.end)
    assert (second.target_start, second.target_end) == (None, None)
    assert second.alternatives == ("完全二叉树",)


@pytest.mark.parametrize(
    ("translation", "want_matched"),
    [
        # Codex 第 2 轮阻塞①：内层术语嵌在外层术语里，外层译法里本来就含内层译法
        ("一棵完全二叉树", [True, True]),
        # 第 3 轮阻塞①：外层没译对时，内层只能在外层译法的区间里认领，不能借用别处的出现
        ("一棵完全的二叉树", [False, False]),
        ("一棵完整二叉树", [False, False]),
        ("完全二元树和一棵二叉树", [False, False]),
        ("一棵完整的树", [False, False]),
    ],
    ids=["outer-contains-inner", "outer-split", "outer-wrong", "borrowed", "both-wrong"],
)
def test_nested_binding_satisfied_inside_outer(translation: str, want_matched: list[bool]) -> None:
    seg = segment(binding("complete binary tree", "完全二叉树"), binding("binary tree", "二叉树"))
    result = check_terms(seg.bindings, ModelAnswer(translation, {}))
    assert [u.matched for u in result.usage] == want_matched


HEAP_TREE = "A heap is a tree."


@pytest.mark.parametrize(
    ("translation", "declared", "want_targets"),
    [
        # 只有一条疑点、声明的译法只出现一次：可以指向它
        ("大堆是一棵树", {1: "大堆"}, [(0, 2), (None, None)]),
        # 声明的译法在译文里出现两次：分不清是哪一次
        ("大堆和大堆是一棵树", {1: "大堆"}, [(None, None), (None, None)]),
        # 声明的是另一个已匹配术语的译法：那一处属于别的术语，不能指过去
        ("树是一棵树", {1: "树"}, [(None, None), (None, None)]),
    ],
    ids=["unique", "declared-twice", "belongs-to-matched-term"],
)
def test_flag_target_only_when_unambiguous(
    translation: str, declared: dict[int, str], want_targets: list[tuple[int | None, ...]]
) -> None:
    seg = segment(
        binding("heap", "二叉堆", text=HEAP_TREE),
        binding("tree", "树", text=HEAP_TREE),
        text=HEAP_TREE,
    )
    result = check_terms(seg.bindings, ModelAnswer(translation, declared))
    assert result.unmatched == (0,)
    (flag,) = mismatch_flags(seg.bindings, result, translation)
    assert [(flag.target_start, flag.target_end), (None, None)] == want_targets


def test_ambiguous_group_flags_have_no_target() -> None:
    """Codex 第 2 轮阻塞①：同一译法整组未匹配、两条都声明同一个词时，不能都指向同一处。"""
    text = "A heap is a tree; every heap has a root."
    seg = segment(
        binding("heap", "二叉堆", text=text),
        binding("heap", "二叉堆", text=text, occurrence=1),
        text=text,
    )
    translation = "大堆是一棵树；每个大堆都有根。"
    result = check_terms(seg.bindings, ModelAnswer(translation, {1: "大堆", 2: "大堆"}))
    assert result.unmatched == (0, 1)
    flags = mismatch_flags(seg.bindings, result, translation)
    assert [(f.target_start, f.target_end) for f in flags] == [(None, None), (None, None)]


def test_flag_target_avoids_claimed_span() -> None:
    """Codex 第 3 轮阻塞②：声明的「堆」只出现在已匹配的「二叉堆」里，不能指过去。"""
    text = "binary heap and heap"
    seg = segment(
        binding("binary heap", "二叉堆", text=text),
        binding("heap", "堆", text=text, occurrence=1),
        text=text,
    )
    cases = [
        ("二叉堆和堡垒", "堆", (None, None)),  # 声明的「堆」只在已匹配的「二叉堆」里
        ("二叉堆和土丘", "土丘", (4, 6)),  # 声明的译法独立且唯一：照常指向它
    ]
    for translation, declared, want in cases:
        result = check_terms(seg.bindings, ModelAnswer(translation, {2: declared}))
        assert result.unmatched == (1,)
        (flag,) = mismatch_flags(seg.bindings, result, translation)
        assert (flag.target_start, flag.target_end) == want, translation


@pytest.mark.parametrize(
    ("second", "translation", "want_matched"),
    [
        # 完全相同的区间：不算嵌套，各自要求独立出现
        ("binary heap", "二叉堆", [True, False]),
        ("binary heap", "二叉堆和堆积", [True, True]),
        # 部分重叠（不是包含）：不算嵌套
        ("heap is", "二叉堆", [True, False]),
        ("heap is", "二叉堆是堆积", [True, True]),
    ],
    ids=["same-span-missing", "same-span-both", "partial-missing", "partial-both"],
)
def test_same_or_partial_spans_are_not_nested(
    second: str, translation: str, want_matched: list[bool]
) -> None:
    """Codex 第 3 轮后续改进：固定完全相同区间与部分重叠区间的非嵌套行为。"""
    seg = segment(binding("binary heap", "二叉堆"), binding(second, "堆积"))
    result = check_terms(seg.bindings, ModelAnswer(translation, {}))
    assert [u.matched for u in result.usage] == want_matched
