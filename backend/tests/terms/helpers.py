"""抽取测试共用：小词库、课程、段落和模型 JSON 回答的构造工具。"""

import json
from typing import Any

from app.contract.common import CourseContext, SegmentRole, Subject
from app.llm.types import Completion, Usage
from app.services.types import SourceSegment
from app.terms.seed import SeedLexicon, parse_seed_lexicon

UPSTREAM_MODEL = "deepseek-flash-0601"

COURSE = CourseContext(
    course_name="数据结构",
    subject=Subject.CS,
    textbook="Open Data Structures",
    syllabus_keywords=["树", "堆"],
)


def _entry(lemma: str, translation: str, *aliases: str) -> dict[str, Any]:
    return {
        "lemma": lemma,
        "subject_tag": "ds",
        "topic": "general",
        "translation": translation,
        "gloss": f"{translation}的释义",
        "aliases": list(aliases),
    }


def small_lexicon() -> SeedLexicon:
    return parse_seed_lexicon(
        {
            "version": 1,
            "entries": [
                _entry("binary tree", "二叉树"),
                _entry("complete binary tree", "完全二叉树"),
                _entry("heap", "堆", "heaps"),
                _entry("binary search tree", "二叉查找树", "BST"),
                _entry("B+ tree", "B+树"),
                _entry("key", "关键字", "keys"),
            ],
        }
    )


def segment(text: str, sid: str = "s1", role: SegmentRole = SegmentRole.BODY) -> SourceSegment:
    return SourceSegment(id=sid, text=text, role=role)


def model_term(
    surface: str,
    *,
    segment_id: str = "s1",
    lemma: str | None = None,
    senses: list[tuple[str, str]] | None = None,
    chosen: int = 0,
    confidence: float = 0.8,
) -> dict[str, Any]:
    return {
        "segment_id": segment_id,
        "surface": surface,
        "lemma": lemma or surface.lower(),
        "senses": [
            {"translation": t, "gloss": g} for t, g in (senses or [(f"{surface}译名", "释义")])
        ],
        "chosen": chosen,
        "confidence": confidence,
    }


def answer(*terms: dict[str, Any]) -> str:
    return json.dumps({"terms": list(terms)}, ensure_ascii=False)


def completion(text: str) -> Completion:
    return Completion(
        text=text,
        finish_reason="stop",
        model_id=UPSTREAM_MODEL,
        usage=Usage(input_tokens=100, output_tokens=20),
    )
