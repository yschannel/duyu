"""术语核对与 `TERM_MISMATCH` 疑点（backend-api.md 第 3 节）。

`matched` 由服务端按译文判断，不只信模型自己的声明（准确优先）。核对以**译文区间**为单位认领，
判断不了就判未匹配——宁可多标疑点，也不漏标：

1. 顶层绑定（原文区间不在别的绑定里）：各译法在译文里的独立出现，长的译法先占位置，短的只能
   用没被占的出现（「二叉堆」里的「堆」不算 heap）。同一译法被多个绑定要求时要出现相应次数，
   不够时这一组全部判为未匹配。
2. 嵌套绑定（原文区间严格落在一个更长的绑定里，如 complete binary tree 里的 binary tree）：
   外层必须已匹配、外层译法在译文里**只认领到一处**；在那一处里，同一外层下的各内层译法同样
   按"长的先占位置"认领，同一译法的内层要认领到足够次数；否则这一组内层全部判为未匹配，
   不借用译文别处的出现（Codex 第 3–5 轮）。
3. 疑点只给原文区间，**target 一律为 null**：按文本推断不出可靠的译文位置（Codex 第 2–4 轮
   都构造出了指错的例子），而契约允许 null。精确定位留给后续的 `translate.v2`
   （模型在译文里标出术语，服务端按标记核对）。

`used_translation` 只记录确实出现在译文里的译法，找不到时为空串。
没有指定译法的绑定（只在评测里出现）记录模型声明且出现在译文里的译法，不触发修复。
"""

from collections import Counter
from dataclasses import dataclass

from app.contract.common import SuspectKind
from app.contract.translate import TermUsage
from app.services.types import Flag, SegmentBinding
from app.translate.output import ModelAnswer

Span = tuple[int, int]


@dataclass(frozen=True)
class TermCheck:
    usage: tuple[TermUsage, ...]
    unmatched: tuple[int, ...]  # 有指定译法却没用上的绑定下标


def _declared(answer: ModelAnswer, n: int) -> str:
    value = answer.used.get(n, "")
    return value if value and value in answer.translation else ""


def _occurrences(text: str, word: str) -> list[Span]:
    spans: list[Span] = []
    start = text.find(word)
    while start >= 0:
        spans.append((start, start + len(word)))
        start = text.find(word, start + 1)
    return spans


def _claim(text: str, translations: set[str]) -> dict[str, list[Span]]:
    """各译法在译文里的独立出现：长的译法先占住位置，短的只取没被占的出现。"""
    taken = [False] * len(text)
    claimed: dict[str, list[Span]] = {}
    for t in sorted(translations, key=lambda s: (-len(s), s)):
        spans = claimed.setdefault(t, [])
        for start, end in _occurrences(text, t):
            if not any(taken[start:end]):
                taken[start:end] = [True] * (end - start)
                spans.append((start, end))
    return claimed


def _parent(bindings: tuple[SegmentBinding, ...], i: int) -> int | None:
    """原文区间严格包含绑定 i 的最长绑定；没有时为 None（完全相同或部分重叠都不算嵌套）。"""
    b = bindings[i]
    containing = [
        j
        for j, o in enumerate(bindings)
        if j != i and o.start <= b.start and b.end <= o.end and o.end - o.start > b.end - b.start
    ]
    return max(containing, key=lambda j: bindings[j].end - bindings[j].start, default=None)


def _top_matched(
    bindings: tuple[SegmentBinding, ...], parents: list[int | None], claimed: dict[str, list[Span]]
) -> dict[int, bool]:
    required = Counter(
        b.translation for i, b in enumerate(bindings) if b.translation and parents[i] is None
    )
    return {
        i: len(claimed.get(b.translation, [])) >= required[b.translation]
        for i, b in enumerate(bindings)
        if b.translation and parents[i] is None
    }


def _nested_matched(
    bindings: tuple[SegmentBinding, ...],
    parents: list[int | None],
    claimed: dict[str, list[Span]],
    top: dict[int, bool],
    text: str,
) -> dict[int, bool]:
    """按（外层, 译法）分组：外层已匹配且只认领到一处；在那一处里，同一外层下的各内层译法
    同样按"长的先占位置"认领（不同译法不重复计入同一段文字，Codex 第 5 轮），次数够才算用上。"""
    groups: dict[int, dict[str, list[int]]] = {}
    for i, b in enumerate(bindings):
        p = parents[i]
        if p is not None and b.translation:
            groups.setdefault(p, {}).setdefault(b.translation, []).append(i)
    result: dict[int, bool] = {}
    for p, by_translation in groups.items():
        spans = claimed.get(bindings[p].translation or "", [])
        unique = top.get(p, False) and len(spans) == 1
        inner = _claim(text[spans[0][0] : spans[0][1]], set(by_translation)) if unique else {}
        for translation, members in by_translation.items():
            ok = unique and len(inner.get(translation, [])) >= len(members)
            result.update(dict.fromkeys(members, ok))
    return result


def check_terms(bindings: tuple[SegmentBinding, ...], answer: ModelAnswer) -> TermCheck:
    text = answer.translation
    parents = [_parent(bindings, i) for i in range(len(bindings))]
    top_translations = {
        b.translation for i, b in enumerate(bindings) if b.translation and parents[i] is None
    }
    claimed = _claim(text, top_translations)
    top = _top_matched(bindings, parents, claimed)
    nested = _nested_matched(bindings, parents, claimed, top, text)
    usage: list[TermUsage] = []
    unmatched: list[int] = []
    for i, b in enumerate(bindings):
        declared = _declared(answer, i + 1)
        if b.translation is None:
            matched = bool(declared)
        else:
            matched = top[i] if parents[i] is None else nested[i]
            if not matched:
                unmatched.append(i)
        used = b.translation if matched and b.translation else declared
        usage.append(
            TermUsage(term_id=b.term_id, source=b.source, used_translation=used, matched=matched)
        )
    return TermCheck(usage=tuple(usage), unmatched=tuple(unmatched))


def mismatch_flags(
    bindings: tuple[SegmentBinding, ...], check: TermCheck, translation: str
) -> tuple[Flag, ...]:
    """每个没用上指定译法的绑定一条，只给原文区间（模块说明第 3 条）。"""
    flags = []
    for i in check.unmatched:
        b = bindings[i]
        expected = b.translation or ""
        flags.append(
            Flag(
                kind=SuspectKind.TERM_MISMATCH,
                source_start=b.start,
                source_end=b.end,
                target_start=None,
                target_end=None,
                detail=f"译文没有使用指定译法「{expected}」",
                alternatives=(expected,),
            )
        )
    return tuple(flags)
