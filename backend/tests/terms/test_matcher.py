"""种子词库匹配：整词、不分大小写、别名、最长优先、空白宽松；偏移是码点下标。"""

from itertools import pairwise

import pytest

from app.terms.matcher import SeedMatcher
from app.terms.seed import load_default_seed_lexicon
from tests.terms.helpers import small_lexicon


def _hits(text: str, tag: str = "ds") -> list[tuple[str, int, int, str]]:
    matcher = SeedMatcher(small_lexicon())
    return [(h.entry.lemma, h.start, h.end, h.surface) for h in matcher.find(tag, text)]


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("A heap.", [("heap", 2, 6, "heap")]),
        ("Heaps grow.", [("heap", 0, 5, "Heaps")]),
        ("a complete binary tree", [("complete binary tree", 2, 22, "complete binary tree")]),
        ("a binary tree", [("binary tree", 2, 13, "binary tree")]),
        ("the BST and a key", [("binary search tree", 4, 7, "BST"), ("key", 14, 17, "key")]),
        ("a B+ tree index", [("B+ tree", 2, 9, "B+ tree")]),
        ("binary tree", [("binary tree", 0, 11, "binary tree")]),
        ("binary\n  tree", [("binary tree", 0, 13, "binary\n  tree")]),
        ("𝑥 is a key", [("key", 7, 10, "key")]),
        # 复数：词库没收的复数写法也算同一条，切出的是完整的复数写法
        ("two binary search trees", [("binary search tree", 4, 23, "binary search trees")]),
        ("two BSTs", [("binary search tree", 4, 8, "BSTs")]),
        ("complete binary trees", [("complete binary tree", 0, 21, "complete binary trees")]),
        ("B+ trees", [("B+ tree", 0, 8, "B+ trees")]),
    ],
)
def test_finds_seed_terms(text: str, expected: list[tuple[str, int, int, str]]) -> None:
    assert _hits(text) == expected


@pytest.mark.parametrize(
    "text",
    ["heapsort", "keyboard", "a heap-ordered tree", "monkey", "BSTss", "binary trees2", ""],
)
def test_does_not_match_inside_words(text: str) -> None:
    assert _hits(text) == []


def test_other_subject_tag_has_no_hits() -> None:
    assert _hits("a heap", tag="math") == []


def test_hits_do_not_overlap_and_are_sorted() -> None:
    hits = _hits("keys of a complete binary tree heap")
    assert [h[0] for h in hits] == ["key", "complete binary tree", "heap"]
    assert all(a[2] <= b[1] for a, b in pairwise(hits))


@pytest.mark.parametrize(
    "text",
    [
        "a bınary tree",  # 无点 i：Unicode 大小写折叠后等于 I
        "the Key",  # 开尔文符号：折叠后等于 k
        "the keу",  # 西里尔 у 不会折叠，作对照
        "BİNARY TREE",  # 带点大写 I
    ],
)
def test_non_ascii_lookalikes_do_not_match_or_crash(text: str) -> None:
    for lexicon in (small_lexicon(), load_default_seed_lexicon()):
        hits = SeedMatcher(lexicon).find("ds", text)
        assert all(hit.surface.isascii() for hit in hits)


def test_non_breaking_space_still_counts_as_a_gap() -> None:
    (hit,) = SeedMatcher(small_lexicon()).find("ds", "a binary tree")
    assert hit.entry.lemma == "binary tree"
