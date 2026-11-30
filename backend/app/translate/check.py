"""术语核对与 `TERM_MISMATCH` 疑点（backend-api.md 第 3 节）。

`matched` 由服务端按译文判断，不只信模型自己的声明（准确优先）。核对以**译文区间**为单位认领：

1. 顶层绑定（原文区间不在别的绑定里）：各译法在译文里的独立出现，长的译法先占位置，短的只能
   用没被占的出现（「二叉堆」里的「堆」不算 heap）。同一译法被多个绑定要求时要出现相应次数，
   不够时这一组全部判为未匹配——分不清哪一处没译对，宁可多标，也不指错位置。
2. 嵌套绑定（原文区间严格落在一个更长的绑定里，如 complete binary tree 里的 binary tree）：
   只能在**外层已匹配、且外层译法认领到的区间里**找到自己的译法才算用上；外层没译对时，
   不借用译文别处的出现（Codex 第 3 轮阻塞①）。
3. 疑点的 target 只指向**没被任何已认领区间占用**、且唯一的一处模型声明的译法；其余情况为
   null（Codex 第 3 轮阻塞②）。

这仍是按文本推断的对应关系；让模型在译文里也标出术语、按标记精确核对，是后续的
`translate.v2` 方案。`used_translation` 只记录确实出现在译文里的译法，找不到时为空串。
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
    claimed: tuple[Span, ...] = ()  # 顶层译法在译文里认领到的区间（码点下标）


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


def _nested_matched(inner: str, text: str, outer_spans: list[Span]) -> bool:
    """内层译法要落在外层译法认领到的某个区间里（区间里的文字就是外层译法）。"""
    return any(inner in text[start:end] for start, end in outer_spans)


def check_terms(bindings: tuple[SegmentBinding, ...], answer: ModelAnswer) -> TermCheck:
    text = answer.translation
    parents = [_parent(bindings, i) for i in range(len(bindings))]
    top = {b.translation for i, b in enumerate(bindings) if b.translation and parents[i] is None}
    claimed = _claim(text, top)
    matched_top = _top_matched(bindings, parents, claimed)
    usage: list[TermUsage] = []
    unmatched: list[int] = []
    for i, b in enumerate(bindings):
        declared = _declared(answer, i + 1)
        p = parents[i]
        if b.translation is None:
            matched = bool(declared)
        elif p is None:
            matched = matched_top[i]
        else:
            outer_spans = claimed.get(bindings[p].translation or "", [])
            matched = matched_top.get(p, False) and _nested_matched(
                b.translation, text, outer_spans
            )
        used = b.translation if matched and b.translation else declared
        if b.translation is not None and not matched:
            unmatched.append(i)
        usage.append(
            TermUsage(term_id=b.term_id, source=b.source, used_translation=used, matched=matched)
        )
    spans = tuple(s for group in claimed.values() for s in group)
    return TermCheck(usage=tuple(usage), unmatched=tuple(unmatched), claimed=spans)


def _target(
    used: str, translation: str, check: TermCheck, shared: bool
) -> Span | tuple[None, None]:
    if not used or shared:
        return None, None
    free = [
        (start, end)
        for start, end in _occurrences(translation, used)
        if not any(start < c_end and c_start < end for c_start, c_end in check.claimed)
    ]
    return free[0] if len(free) == 1 else (None, None)


def mismatch_flags(
    bindings: tuple[SegmentBinding, ...], check: TermCheck, translation: str
) -> tuple[Flag, ...]:
    """每个没用上指定译法的绑定一条；target 规则见模块说明第 3 条。"""
    used_counts = Counter(check.usage[i].used_translation for i in check.unmatched)
    flags = []
    for i in check.unmatched:
        b = bindings[i]
        expected = b.translation or ""
        used = check.usage[i].used_translation
        target_start, target_end = _target(used, translation, check, used_counts[used] > 1)
        flags.append(
            Flag(
                kind=SuspectKind.TERM_MISMATCH,
                source_start=b.start,
                source_end=b.end,
                target_start=target_start,
                target_end=target_end,
                detail=f"译文没有使用指定译法「{expected}」",
                alternatives=(expected,),
            )
        )
    return tuple(flags)
