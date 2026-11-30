"""术语核对与 `TERM_MISMATCH` 疑点（backend-api.md 第 3 节）。

`matched` 由服务端按译文判断，不只信模型自己的声明（准确优先）：有指定译法的绑定，译文里
必须真的出现该译法；同一译法被多个绑定要求时，译文里要出现相应次数，按绑定顺序依次认领。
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


def check_terms(bindings: tuple[SegmentBinding, ...], answer: ModelAnswer) -> TermCheck:
    claimed: Counter[str] = Counter()
    usage: list[TermUsage] = []
    unmatched: list[int] = []
    for i, b in enumerate(bindings):
        declared = _declared(answer, i + 1)
        if b.translation is None:
            used, matched = declared, bool(declared)
        else:
            matched = answer.translation.count(b.translation) > claimed[b.translation]
            if matched:
                claimed[b.translation] += 1
                used = b.translation
            else:
                used = declared
                unmatched.append(i)
        usage.append(
            TermUsage(term_id=b.term_id, source=b.source, used_translation=used, matched=matched)
        )
    return TermCheck(usage=tuple(usage), unmatched=tuple(unmatched))


def mismatch_flags(
    bindings: tuple[SegmentBinding, ...], check: TermCheck, translation: str
) -> tuple[Flag, ...]:
    """每个没用上指定译法的绑定一条；译文里能找到模型实际用的译法时，target 指向它。"""
    flags = []
    for i in check.unmatched:
        b = bindings[i]
        expected = b.translation or ""
        used = check.usage[i].used_translation
        at = translation.find(used) if used else -1
        flags.append(
            Flag(
                kind=SuspectKind.TERM_MISMATCH,
                source_start=b.start,
                source_end=b.end,
                target_start=at if at >= 0 else None,
                target_end=at + len(used) if at >= 0 else None,
                detail=f"译文没有使用指定译法「{expected}」",
                alternatives=(expected,),
            )
        )
    return tuple(flags)
