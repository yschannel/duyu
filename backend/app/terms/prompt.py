"""抽取提示词：模板读取复用 `app/translate/prompt.py` 的 `load_template`（`## system` 与
`## repair` 两节），这里只负责把一批段落渲染成 messages。

用户消息是一段 JSON：`course`、`segments`（id、role、text 原样）、`known_terms`（这批段落里
已经命中种子词库的 lemma，告诉模型不必再给）。进了 messages 的内容自动参与网关缓存键。
"""

import json
from collections.abc import Sequence

from app.contract.common import CourseContext
from app.llm.types import Message
from app.services.types import SourceSegment
from app.translate.prompt import PromptTemplate


def _dumps(payload: object) -> str:
    return json.dumps(payload, ensure_ascii=False, sort_keys=True)


def render_messages(
    template: PromptTemplate,
    course: CourseContext,
    segments: Sequence[SourceSegment],
    known_terms: Sequence[str],
) -> tuple[Message, ...]:
    payload = {
        "course": course.model_dump(mode="json"),
        "segments": [{"id": s.id, "role": s.role.value, "text": s.text} for s in segments],
        "known_terms": list(known_terms),
    }
    return (
        Message(role="system", content=template.system),
        Message(role="user", content=_dumps(payload)),
    )


def render_repair(
    template: PromptTemplate, first: tuple[Message, ...], previous_answer: str
) -> tuple[Message, ...]:
    return (
        *first,
        Message(role="assistant", content=previous_answer),
        Message(role="user", content=template.repair),
    )
