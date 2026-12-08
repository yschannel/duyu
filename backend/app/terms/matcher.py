"""在段落原文里找术语：种子词库匹配，以及给模型交回的 surface 定位。

- 整词匹配：前后不能紧挨字母、数字或连字符（`heapsort`、`heap-ordered` 里不算 `heap`）；
- 不分大小写；词与词之间的空白宽松（换行、不换行空格、连续空格都算一个空白），
  与 lemmaKey 的"合并连续空白"一致；返回的 surface 是原文切片，保持原样；
- 词库匹配同一位置取最长的写法，结果互不重叠；
- 偏移是码点下标，由接口层转成 UTF-16（backend-api.md 第 0 节）。
"""

import re
from collections.abc import Iterable
from dataclasses import dataclass

from app.terms.seed import SeedEntry, SeedLexicon

_BEFORE = r"(?<![A-Za-z0-9\-])"
_AFTER = r"(?![A-Za-z0-9\-])"
# 与 seed.py 的 lemmaKey 一致：空白不含 U+0085
_GAP = r"[^\S\x85]+"


def _body(surface: str) -> str:
    return _GAP.join(re.escape(word) for word in surface.split())


def surface_pattern(surfaces: Iterable[str]) -> re.Pattern[str]:
    """若干写法合成一个整词、不分大小写的正则；长的写法排在前面，同一位置优先匹配。"""
    bodies = sorted({_body(s) for s in surfaces if s.strip()}, key=len, reverse=True)
    if not bodies:
        return re.compile(r"(?!)")
    return re.compile(f"{_BEFORE}(?:{'|'.join(bodies)}){_AFTER}", re.IGNORECASE)


@dataclass(frozen=True)
class SeedHit:
    entry: SeedEntry
    start: int
    end: int
    surface: str


class SeedMatcher:
    """按 subject_tag 建一个合成正则；`find` 返回按位置排序、互不重叠的命中。"""

    def __init__(self, lexicon: SeedLexicon) -> None:
        self._lexicon = lexicon
        surfaces: dict[str, list[str]] = {}
        for entry in lexicon.entries:
            surfaces.setdefault(entry.subject_tag, []).extend((entry.lemma, *entry.aliases))
        self._patterns = {tag: surface_pattern(items) for tag, items in surfaces.items()}

    def find(self, subject_tag: str, text: str) -> list[SeedHit]:
        pattern = self._patterns.get(subject_tag)
        if pattern is None:
            return []
        hits = []
        for match in pattern.finditer(text):
            entry = self._lexicon.find(subject_tag, match.group())
            if entry is None:  # 合成正则只由词库写法组成，按 lemmaKey 一定查得到
                raise AssertionError("词库匹配结果查不到词条")
            hits.append(SeedHit(entry, match.start(), match.end(), match.group()))
        return hits
