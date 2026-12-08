"""在段落原文里找术语：种子词库匹配，以及给模型交回的 surface 定位。

- 整词匹配：前后不能紧挨字母、数字或连字符（`heapsort`、`heap-ordered` 里不算 `heap`）；
- 只按 ASCII 规则不分大小写（`bınary`、开尔文符号 `K` 不算命中）；
  词与词之间的空白宽松（换行、不换行空格、连续空格都算一个空白），
  与 lemmaKey 的"合并连续空白"一致；返回的 surface 是原文切片，保持原样；
- 词库匹配同一位置取最长的写法，结果互不重叠；词库的写法末尾可以多一个 `s` / `es`
  （词库多数条目没收复数别名；不允许的话 `binary search trees` 会被切成词库里的
  `binary search` 加 `trees`）。查词条时先按原样查，查不到再去掉复数后缀；
  模型交回的 surface 仍按原样定位，与评测金标准的展开规则一致；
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
    # 词本身只按 ASCII 规则忽略大小写：Unicode 折叠会让 `bınary`、开尔文符号 `K` 命中
    # 词库写法，但词库按 lemmaKey 查不到；空白仍按 Unicode 判断（不换行空格算空白）
    return _GAP.join(f"(?a:{re.escape(word)})" for word in surface.split())


def surface_pattern(surfaces: Iterable[str], *, plural: bool = False) -> re.Pattern[str]:
    """若干写法合成一个整词、不分大小写的正则；长的写法排在前面，同一位置优先匹配。

    `plural` 时每种写法末尾可多一个 `s` / `es`。
    """
    bodies = sorted({_body(s) for s in surfaces if s.strip()}, key=len, reverse=True)
    if not bodies:
        return re.compile(r"(?!)")
    suffix = "(?a:(?:e?s)?)" if plural else ""
    return re.compile(f"{_BEFORE}(?:{'|'.join(bodies)}){suffix}{_AFTER}", re.IGNORECASE)


def _singular_candidates(surface: str) -> tuple[str, ...]:
    lower = surface.lower()
    candidates = [surface]
    if lower.endswith("es"):
        candidates.append(surface[:-2])
    if lower.endswith("s"):
        candidates.append(surface[:-1])
    return tuple(candidates)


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
        self._patterns = {
            tag: surface_pattern(items, plural=True) for tag, items in surfaces.items()
        }

    def find(self, subject_tag: str, text: str) -> list[SeedHit]:
        pattern = self._patterns.get(subject_tag)
        if pattern is None:
            return []
        hits = []
        for match in pattern.finditer(text):
            entry = next(
                (
                    found
                    for candidate in _singular_candidates(match.group())
                    if (found := self._lexicon.find(subject_tag, candidate)) is not None
                ),
                None,
            )
            if entry is None:  # 合成正则只由词库写法（可带复数后缀）组成，一定查得到
                raise AssertionError("词库匹配结果查不到词条")
            hits.append(SeedHit(entry, match.start(), match.end(), match.group()))
        return hits
