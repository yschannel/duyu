"""把词库命中和模型回答合成响应里的术语（偏移仍是码点下标）。

规则（按顺序）：
1. 词库命中是候选，义项取词库，`authority = STANDARD`，置信度 `SEED_CONFIDENCE`；
2. 模型的每一条：段落必须在本次请求里、surface 和 lemma 都要过 `is_term` 护栏
   （公式和变量名不收），surface 由服务端在原文里整词定位（模型不报偏移）。每个出现位置：
   - 完整包含词库命中（更长的术语，如 `splay tree` 包住词库的 `tree`）：模型的胜出，
     被包住的词库命中去掉——与"取最长的完整术语"一致；
   - 与词库命中跨度相同，或交叉重叠，或与先前收下的模型位置重叠：丢掉这个位置；
   一处都没剩就整条丢掉；
3. 模型给的 lemma 或 surface 按 lemmaKey 落在词库里：仍按词库的 STANDARD 义项输出；
4. 其余按 lemmaKey 合并成一个 MODEL 术语：义项按译名去重；`chosen_sense_index` 取第一次
   选中的义项；置信度取各次的最小值，各段选的义项不一致时再压到 `SPLIT_CONFIDENCE_CAP`
   （低于阈值 0.6，客户端会标疑点）。
"""

from collections.abc import Sequence
from dataclasses import dataclass, field

from app.contract.common import Authority
from app.contract.extract import ExtractedSense
from app.services.types import FoundOccurrence, FoundTerm, SourceSegment
from app.terms.matcher import SeedHit, surface_pattern
from app.terms.model_output import ModelTerm
from app.terms.seed import SeedEntry, SeedLexicon, is_term, lemma_key

SEED_CONFIDENCE = 0.95
SPLIT_CONFIDENCE_CAP = 0.5


@dataclass
class _Term:
    lemma: str
    senses: list[ExtractedSense]
    occurrences: list[FoundOccurrence] = field(default_factory=list)
    confidences: list[float] = field(default_factory=list)
    chosen: list[str] = field(default_factory=list)  # 每次选中的译名


class _Builder:
    def __init__(self, segments: Sequence[SourceSegment], lexicon: SeedLexicon, tag: str) -> None:
        self._texts = {s.id: s.text for s in segments}
        self._order = {s.id: i for i, s in enumerate(segments)}
        self._lexicon = lexicon
        self._tag = tag
        self._seed: dict[str, list[SeedHit]] = {}
        self._model_spans: dict[str, list[tuple[int, int]]] = {}
        self._terms: dict[str, _Term] = {}
        self.dropped = 0

    def _accept(self, occ: FoundOccurrence) -> bool:
        """按模块说明的规则判断模型的出现位置能否收下；收下时去掉被它包住的词库命中。"""
        start, end = occ.start, occ.end
        if any(start < e and s < end for s, e in self._model_spans.get(occ.segment_id, [])):
            return False
        hits = self._seed.get(occ.segment_id, [])
        overlapping = [h for h in hits if start < h.end and h.start < end]
        contained = [h for h in overlapping if start <= h.start and h.end <= end]
        if len(contained) != len(overlapping) or any(
            (h.start, h.end) == (start, end) for h in contained
        ):
            return False
        self._seed[occ.segment_id] = [h for h in hits if h not in contained]
        self._model_spans.setdefault(occ.segment_id, []).append((start, end))
        return True

    def _standard(self, entry: SeedEntry) -> _Term:
        sense = ExtractedSense(
            subject_tag=entry.subject_tag,
            translation=entry.translation,
            gloss=entry.gloss,
            authority=Authority.STANDARD,
        )
        key = lemma_key(entry.lemma)
        return self._terms.setdefault(key, _Term(entry.lemma, [sense], [], [SEED_CONFIDENCE]))

    def add_seed_hits(self, hits: dict[str, list[SeedHit]]) -> None:
        self._seed = {segment_id: list(items) for segment_id, items in hits.items()}

    def _locate(self, term: ModelTerm) -> list[FoundOccurrence]:
        text = self._texts[term.segment_id]
        found = []
        for match in surface_pattern([term.surface]).finditer(text):
            occ = FoundOccurrence(term.segment_id, match.start(), match.end(), match.group())
            if self._accept(occ):
                found.append(occ)
        return found

    def add_model_term(self, term: ModelTerm) -> None:
        if term.segment_id not in self._texts or not (
            is_term(term.surface) and is_term(term.lemma)
        ):
            self.dropped += 1
            return
        occurrences = self._locate(term)
        if not occurrences:
            self.dropped += 1
            return
        entry = self._lexicon.find(self._tag, term.lemma) or self._lexicon.find(
            self._tag, term.surface
        )
        target = self._standard(entry) if entry else self._model(term)
        target.occurrences.extend(occurrences)

    def _model(self, term: ModelTerm) -> _Term:
        key = lemma_key(term.lemma)
        built = self._terms.setdefault(key, _Term(term.lemma, []))
        for sense in term.senses:
            if all(s.translation != sense.translation for s in built.senses):
                built.senses.append(
                    ExtractedSense(
                        subject_tag=self._tag,
                        translation=sense.translation,
                        gloss=sense.gloss,
                        authority=Authority.MODEL,
                    )
                )
        built.confidences.append(term.confidence)
        built.chosen.append(term.senses[term.chosen].translation)
        return built

    def _found(self, term: _Term) -> FoundTerm:
        occurrences = sorted(term.occurrences, key=lambda o: (self._order[o.segment_id], o.start))
        confidence = min(term.confidences)
        chosen = 0
        if term.chosen:
            chosen = next(i for i, s in enumerate(term.senses) if s.translation == term.chosen[0])
            if len(set(term.chosen)) > 1:
                confidence = min(confidence, SPLIT_CONFIDENCE_CAP)
        return FoundTerm(
            lemma=term.lemma,
            occurrences=tuple(occurrences),
            senses=tuple(term.senses),
            chosen_sense_index=chosen,
            confidence=confidence,
        )

    def build(self) -> tuple[FoundTerm, ...]:
        for segment_id, hits in self._seed.items():
            for hit in hits:
                occ = FoundOccurrence(segment_id, hit.start, hit.end, hit.surface)
                self._standard(hit.entry).occurrences.append(occ)
        terms = [self._found(t) for t in self._terms.values() if t.occurrences]
        terms.sort(key=lambda t: (self._order[t.occurrences[0].segment_id], t.occurrences[0].start))
        return tuple(terms)


@dataclass(frozen=True)
class Resolved:
    terms: tuple[FoundTerm, ...]
    dropped: int


def resolve(
    segments: Sequence[SourceSegment],
    seed_hits: dict[str, list[SeedHit]],
    model_terms: Sequence[ModelTerm],
    lexicon: SeedLexicon,
    tag: str,
) -> Resolved:
    builder = _Builder(segments, lexicon, tag)
    builder.add_seed_hits(seed_hits)
    for term in model_terms:
        builder.add_model_term(term)
    return Resolved(builder.build(), builder.dropped)
