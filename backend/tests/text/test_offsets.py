"""HTTP 边界的偏移转换：UTF-16 码元 ↔ Python 码点下标（backend-api.md 第 0 节，ADR-0003 D5）。"""

import pytest

from app.text.offsets import OffsetError, index_to_utf16, utf16_length, utf16_to_index

X = "\U0001d465"  # 数学斜体 𝑥，占 2 个 UTF-16 码元

# (名称, 文本, [(UTF-16 偏移, 码点下标), ...])
PAIRS = [
    ("空串", "", [(0, 0)]),
    ("ASCII", "abc", [(0, 0), (1, 1), (3, 3)]),
    ("基本平面汉字", "二叉堆", [(0, 0), (2, 2), (3, 3)]),
    ("补充平面字符在中间", f"a{X}b", [(0, 0), (1, 1), (3, 2), (4, 3)]),
    ("连续两个补充平面字符", f"{X}{X}", [(0, 0), (2, 1), (4, 2)]),
    ("单独的代理码元按 1 个码元算", "\ud835a", [(0, 0), (1, 1), (2, 2)]),
]


@pytest.mark.parametrize(
    ("text", "pairs"), [(t, p) for _, t, p in PAIRS], ids=[n for n, _, _ in PAIRS]
)
def test_conversion_is_exact_in_both_directions(text: str, pairs: list[tuple[int, int]]) -> None:
    for utf16, index in pairs:
        assert utf16_to_index(text, utf16) == index
        assert index_to_utf16(text, index) == utf16


@pytest.mark.parametrize(
    ("text", "expected"),
    [("", 0), ("abc", 3), ("二叉堆", 3), (f"a{X}b", 4), (f"{X}{X}", 4)],
)
def test_utf16_length(text: str, expected: int) -> None:
    assert utf16_length(text) == expected


@pytest.mark.parametrize(
    ("text", "offset"),
    [
        (f"a{X}b", 2),  # 落在代理对中间
        (f"{X}", 1),
        ("abc", -1),
        ("abc", 4),
        ("", 1),
    ],
)
def test_invalid_utf16_offsets_are_rejected(text: str, offset: int) -> None:
    with pytest.raises(OffsetError):
        utf16_to_index(text, offset)


@pytest.mark.parametrize(("text", "index"), [("abc", -1), ("abc", 4), (f"{X}", 2)])
def test_invalid_indexes_are_rejected(text: str, index: int) -> None:
    with pytest.raises(OffsetError):
        index_to_utf16(text, index)
