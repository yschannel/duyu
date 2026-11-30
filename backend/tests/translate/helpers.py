"""翻译实现测试共用：课程、段落、绑定和模型 JSON 回答的构造工具。"""

import json

from app.contract.common import Authority, CourseContext, SegmentRole, Subject
from app.llm.types import Completion, Usage
from app.services.types import SegmentBinding, TranslateInput

COURSE = CourseContext(
    course_name="数据结构",
    subject=Subject.CS,
    textbook="Open Data Structures",
    syllabus_keywords=["树", "堆"],
)
TEXT = "A binary heap is a complete binary tree."
UPSTREAM_MODEL = "deepseek-flash-0601"


def binding(
    source: str,
    translation: str | None,
    *,
    text: str = TEXT,
    term_id: str | None = None,
    occurrence: int = 0,
    confidence: float = 0.9,
) -> SegmentBinding:
    start = -1
    for _ in range(occurrence + 1):
        start = text.index(source, start + 1)
    return SegmentBinding(
        term_id=term_id or f"t_{source.replace(' ', '_')}",
        source=source,
        start=start,
        end=start + len(source),
        translation=translation,
        authority=Authority.STANDARD,
        confidence=confidence,
    )


def segment(
    *bindings: SegmentBinding, text: str = TEXT, segment_id: str = "a1b2c3d4e5f60718"
) -> TranslateInput:
    return TranslateInput(id=segment_id, text=text, role=SegmentRole.BODY, bindings=bindings)


def answer(translation: str, *used: str) -> str:
    """模型按约定格式给出的 JSON 回答；used 依次对应 n = 1, 2, …"""
    terms = [{"n": i + 1, "used_translation": u} for i, u in enumerate(used)]
    return json.dumps({"translation": translation, "terms": terms}, ensure_ascii=False)


def completion(text: str, *, model_id: str = UPSTREAM_MODEL) -> Completion:
    return Completion(
        text=text,
        finish_reason="stop",
        model_id=model_id,
        usage=Usage(input_tokens=100, output_tokens=20),
    )
