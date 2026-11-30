"""术语核对与 `TERM_MISMATCH` 疑点（backend-api.md 第 3 节）。

`matched` 由服务端按译文判断，不只信模型自己的声明（准确优先）：有指定译法的绑定，译文里
必须真的独立出现该译法（不算包含在更长译法里的出现）；同一译法被多个绑定要求时，译文里要
出现相应次数，不够时这一组绑定全部判为未匹配。原文区间嵌在更长绑定里的术语（如 complete
binary tree 里的 binary tree）不参与认领，译文里出现即可。疑点的 target 只在能确定对应哪一处时给出。
`used_translation` 只记录确实出现在译文里的译法，找不到时为空串。
没有指定译法的绑定（只在评测里出现）记录模型声明且出现在译文里的译法，不触发修复。
"""

from collections import Counter
from dataclasses import dataclass

from app.contract.common import SuspectKind
from app.contract.translate import TermUsage
from app.services.types import Flag, SegmentBinding
from app.translate.output import ModelAnswer


@dataclass(frozen=True)
class TermCheck:
    usage: tuple[TermUsage, ...]
    unmatched: tuple[int, ...]  # 有指定译法却没用上的绑定下标


def _declared(answer: ModelAnswer, n: int) -> str:
    value = answer.used.get(n, "")
    return value if value and value in answer.translation else ""


def _available(text: str, translations: set[str]) -> Counter[str]:
    """每个译法在译文里独立出现的次数：长译法先认领位置，短译法只数没被认领的出现。

    这样「二叉堆」里的「堆」不会被当成另一个术语 heap 的译法（Codex 第 1 轮阻塞①）。
    """
    claimed = [False] * len(text)
    counts: Counter[str] = Counter()
    for t in sorted(translations, key=lambda s: (-len(s), s)):
        start = text.find(t)
        while start >= 0:
            end = start + len(t)
            if any(claimed[start:end]):
                start = text.find(t, start + 1)
                continue
            claimed[start:end] = [True] * len(t)
            counts[t] += 1
            start = text.find(t, end)
    return counts


def _nested(bindings: tuple[SegmentBinding, ...], i: int) -> bool:
    """绑定 i 的原文区间是否落在另一个更长的绑定里（如 binary tree 在 complete binary tree 里）。"""
    b = bindings[i]
    return any(
        j != i and o.start <= b.start and b.end <= o.end and o.end - o.start > b.end - b.start
        for j, o in enumerate(bindings)
    )


def check_terms(bindings: tuple[SegmentBinding, ...], answer: ModelAnswer) -> TermCheck:
    nested = {i for i in range(len(bindings)) if _nested(bindings, i)}
    required = Counter(
        b.translation for i, b in enumerate(bindings) if b.translation and i not in nested
    )
    available = _available(answer.translation, set(required))
    usage: list[TermUsage] = []
    unmatched: list[int] = []
    for i, b in enumerate(bindings):
        declared = _declared(answer, i + 1)
        if b.translation is None:
            used, matched = declared, bool(declared)
        else:
            if i in nested:
                # 嵌套的术语译法本来就可能包含在外层译法里（「完全二叉树」含「二叉树」），
                # 不参与独立出现的认领，译文里出现即可（Codex 第 2 轮阻塞①）
                matched = b.translation in answer.translation
            else:
                # 出现次数不够时分不清是哪一处没译对，同一译法的绑定全部判为未匹配，
                # 疑点宁可多标，也不能指错位置（准确优先）
                matched = available[b.translation] >= required[b.translation]
            used = b.translation if matched else declared
            if not matched:
                unmatched.append(i)
        usage.append(
            TermUsage(term_id=b.term_id, source=b.source, used_translation=used, matched=matched)
        )
    return TermCheck(usage=tuple(usage), unmatched=tuple(unmatched))


def _target(
    used: str, translation: str, ambiguous: set[str]
) -> tuple[int, int] | tuple[None, None]:
    if not used or used in ambiguous or translation.count(used) != 1:
        return None, None
    at = translation.find(used)
    return at, at + len(used)


def mismatch_flags(
    bindings: tuple[SegmentBinding, ...], check: TermCheck, translation: str
) -> tuple[Flag, ...]:
    """每个没用上指定译法的绑定一条。

    target 只在能确定对应哪一处时给出：模型声明的译法在译文里只出现一次、只有这一条疑点
    用它、它也不是某个已匹配术语的译法；否则为 null，不指错位置（Codex 第 2 轮阻塞①）。
    """
    used_counts = Counter(check.usage[i].used_translation for i in check.unmatched)
    matched_translations = {
        b.translation for b, u in zip(bindings, check.usage, strict=True) if u.matched
    }
    ambiguous = {t for t, n in used_counts.items() if n > 1} | {
        t for t in matched_translations if t
    }
    flags = []
    for i in check.unmatched:
        b = bindings[i]
        expected = b.translation or ""
        target_start, target_end = _target(check.usage[i].used_translation, translation, ambiguous)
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
