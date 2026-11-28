"""mock 术语抽取：按内置词表整词匹配，不分大小写。不调用模型。

术语按第一次出现的位置排序（请求里的段落顺序，再按段内起点）；出现位置同样排序。
偏移是码点下标，由接口层转成 UTF-16。
"""

import re
from collections.abc import Sequence

from app.contract.common import CourseContext
from app.mock.lexicon import LEXICON, LexiconEntry
from app.services.types import Extraction, FoundOccurrence, FoundTerm, SourceSegment

MOCK_MODEL_ID = "mock"
EXTRACT_PROMPT_VERSION = "extract.mock"


def _pattern(lemma: str) -> re.Pattern[str]:
    return re.compile(rf"(?<!\w){re.escape(lemma)}(?!\w)", re.IGNORECASE)


_PATTERNS = {entry.lemma: _pattern(entry.lemma) for entry in LEXICON}


def _occurrences(
    entry: LexiconEntry, segments: Sequence[SourceSegment]
) -> tuple[FoundOccurrence, ...]:
    found = []
    for segment in segments:
        for match in _PATTERNS[entry.lemma].finditer(segment.text):
            found.append(FoundOccurrence(segment.id, match.start(), match.end(), match.group()))
    return tuple(found)


class MockTermExtractor:
    async def extract(self, course: CourseContext, segments: Sequence[SourceSegment]) -> Extraction:
        order = {segment.id: i for i, segment in enumerate(segments)}
        terms = []
        for entry in LEXICON:
            occurrences = _occurrences(entry, segments)
            if occurrences:
                terms.append(
                    FoundTerm(
                        lemma=entry.lemma,
                        occurrences=occurrences,
                        senses=entry.senses,
                        chosen_sense_index=0,
                        confidence=entry.confidence,
                    )
                )
        terms.sort(key=lambda t: (order[t.occurrences[0].segment_id], t.occurrences[0].start))
        return Extraction(
            terms=tuple(terms), model_id=MOCK_MODEL_ID, prompt_version=EXTRACT_PROMPT_VERSION
        )
