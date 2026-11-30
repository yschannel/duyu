"""翻译提示词：读取 `backend/prompts/<版本>.md`，把一段渲染成 messages。

模板文件里 `## system` 与 `## repair` 两节必填，其余内容（标题、说明）不进提示词。
用户消息是一段 JSON：课程、目标语言、段落角色、原文（术语用 `<term n="k">…</term>` 就地标出）
和术语表（n、term_id、原文、指定译法；没有指定译法时为 null；没能就地标出的绑定另带
start / end 码点下标）。

**`confidence` 不渲染**（ADR-0003 D8）：只改置信度时 messages 不变，网关缓存照常命中。
其余进了 messages 的输入（原文、role、课程、目标语言、绑定的 term_id / 译法 / 位置、模板）
自动参与网关的缓存键；业务代码不另拼缓存键。
"""

import json
from dataclasses import dataclass
from pathlib import Path

from app.contract.common import CourseContext
from app.llm.types import Message
from app.services.types import SegmentBinding, TranslateInput

PROMPTS_DIR = Path(__file__).resolve().parents[2] / "prompts"
REQUIRED_SECTIONS = ("system", "repair")


@dataclass(frozen=True)
class PromptTemplate:
    version: str
    system: str
    repair: str


def _sections(text: str) -> dict[str, str]:
    sections: dict[str, list[str]] = {}
    current: list[str] | None = None
    for line in text.splitlines():
        if line.startswith("## "):
            current = sections.setdefault(line[3:].strip().lower(), [])
        elif current is not None:
            current.append(line)
    return {name: "\n".join(lines).strip() for name, lines in sections.items()}


def load_template(version: str, *, directory: Path = PROMPTS_DIR) -> PromptTemplate:
    sections = _sections((directory / f"{version}.md").read_text(encoding="utf-8"))
    for name in REQUIRED_SECTIONS:
        if not sections.get(name):
            raise ValueError(f"提示词 {version} 缺少非空的 `## {name}` 一节")
    return PromptTemplate(version=version, system=sections["system"], repair=sections["repair"])


def _dumps(payload: object) -> str:
    return json.dumps(payload, ensure_ascii=False, sort_keys=True)


def _marked_text(text: str, bindings: tuple[SegmentBinding, ...]) -> tuple[str, set[int]]:
    """按位置就地标出术语，返回标好的原文和已标出的绑定下标；与已标出的区间重叠的绑定不再标。"""
    order = sorted(range(len(bindings)), key=lambda i: (bindings[i].start, -bindings[i].end))
    pieces: list[str] = []
    marked: set[int] = set()
    pos = 0
    for i in order:
        b = bindings[i]
        if b.start < pos or b.start >= b.end:
            continue
        pieces += [text[pos : b.start], f'<term n="{i + 1}">', text[b.start : b.end], "</term>"]
        marked.add(i)
        pos = b.end
    pieces.append(text[pos:])
    return "".join(pieces), marked


def _term_entry(n: int, b: SegmentBinding, *, marked: bool) -> dict[str, object]:
    entry: dict[str, object] = {
        "n": n,
        "term_id": b.term_id,
        "source": b.source,
        "translation": b.translation,
    }
    if not marked:
        # 没标出的绑定（重叠或区间为空）靠位置区分，位置必须进 messages，
        # 否则挪动位置后缓存仍命中旧结果（Codex 第 1 轮阻塞②）
        entry["start"], entry["end"] = b.start, b.end
    return entry


def render_messages(
    template: PromptTemplate, course: CourseContext, target_lang: str, segment: TranslateInput
) -> tuple[Message, ...]:
    text, marked = _marked_text(segment.text, segment.bindings)
    payload = {
        "course": course.model_dump(mode="json"),
        "target_lang": target_lang,
        "role": segment.role.value,
        "text": text,
        "terms": [
            _term_entry(i + 1, b, marked=i in marked) for i, b in enumerate(segment.bindings)
        ],
    }
    return (
        Message(role="system", content=template.system),
        Message(role="user", content=_dumps(payload)),
    )


def render_repair(
    template: PromptTemplate,
    first: tuple[Message, ...],
    previous_answer: str,
    segment: TranslateInput,
    *,
    unmatched: tuple[int, ...] | None,
) -> tuple[Message, ...]:
    """修复调用的 messages：第一次的对话 + 模型的回答 + 修复要求。

    `unmatched` 是没用上指定译法的绑定下标；None 表示第一次的回答不合约定格式。
    """
    problems = {
        "invalid_format": unmatched is None,
        "unmatched": [
            {
                "n": i + 1,
                "source": segment.bindings[i].source,
                "translation": segment.bindings[i].translation,
            }
            for i in unmatched or ()
        ],
    }
    return (
        *first,
        Message(role="assistant", content=previous_answer),
        Message(role="user", content=f"{template.repair}\n\n{_dumps(problems)}"),
    )
