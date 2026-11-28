"""mock 抽取用的内置小词表。只为联调和黄金样例服务，不是学科种子词库。"""

from dataclasses import dataclass

from app.contract.common import Authority
from app.contract.extract import ExtractedSense


@dataclass(frozen=True)
class LexiconEntry:
    lemma: str
    senses: tuple[ExtractedSense, ...]
    confidence: float


def _sense(tag: str, translation: str, gloss: str, authority: Authority) -> ExtractedSense:
    return ExtractedSense(
        subject_tag=tag, translation=translation, gloss=gloss, authority=authority
    )


LEXICON: tuple[LexiconEntry, ...] = (
    LexiconEntry(
        lemma="binary heap",
        senses=(
            _sense(
                "ds", "二叉堆", "满足堆序性质的完全二叉树，常用于实现优先队列", Authority.STANDARD
            ),
        ),
        confidence=0.93,
    ),
    LexiconEntry(
        lemma="complete binary tree",
        senses=(
            _sense(
                "ds",
                "完全二叉树",
                "除最后一层外每层都填满、最后一层的结点靠左排列的二叉树",
                Authority.STANDARD,
            ),
        ),
        confidence=0.95,
    ),
    LexiconEntry(
        lemma="key",
        senses=(
            _sense("ds", "键", "结点上用于比较和排序的值", Authority.MODEL),
            _sense("crypto", "密钥", "加密和解密时使用的秘密参数", Authority.MODEL),
        ),
        confidence=0.55,
    ),
)
