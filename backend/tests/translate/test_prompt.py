"""提示词模板的读取与渲染：confidence 不进提示词，其余有效输入都进（ADR-0003 D8）。"""

import json
from dataclasses import replace
from pathlib import Path

import pytest

from app.contract.common import SegmentRole
from app.translate.prompt import (
    PromptTemplate,
    load_template,
    render_messages,
    render_repair,
)
from tests.translate.helpers import COURSE, TEXT, binding, segment

TEMPLATE = PromptTemplate(version="translate.test", system="SYSTEM json", repair="REPAIR json")


def _payload(messages: tuple) -> dict:
    return json.loads(messages[-1].content)


def test_product_template_loads() -> None:
    template = load_template("translate.v1")
    assert template.version == "translate.v1"
    # DeepSeek 的 JSON 模式要求提示词里出现 "json"
    assert "json" in template.system.lower()
    assert template.repair


@pytest.mark.parametrize(
    ("content", "problem"),
    [
        ("# 标题\n\n## system\n只有系统段\n", "repair"),
        ("## repair\n只有修复段\n", "system"),
        ("## system\n\n## repair\n修复\n", "system"),
    ],
)
def test_template_sections_required(tmp_path: Path, content: str, problem: str) -> None:
    (tmp_path / "translate.bad.md").write_text(content, encoding="utf-8")
    with pytest.raises(ValueError, match=problem):
        load_template("translate.bad", directory=tmp_path)


def test_render_marks_terms_inline_and_lists_them() -> None:
    seg = segment(binding("binary heap", "二叉堆"), binding("complete binary tree", "完全二叉树"))
    messages = render_messages(TEMPLATE, COURSE, "zh-CN", seg)
    assert [m.role for m in messages] == ["system", "user"]
    assert messages[0].content == "SYSTEM json"
    payload = _payload(messages)
    assert payload["text"] == (
        'A <term n="1">binary heap</term> is a <term n="2">complete binary tree</term>.'
    )
    assert payload["terms"] == [
        {"n": 1, "term_id": "t_binary_heap", "source": "binary heap", "translation": "二叉堆"},
        {
            "n": 2,
            "term_id": "t_complete_binary_tree",
            "source": "complete binary tree",
            "translation": "完全二叉树",
        },
    ]
    assert payload["course"]["course_name"] == "数据结构"
    assert payload["target_lang"] == "zh-CN"
    assert payload["role"] == "BODY"


def test_unbound_term_renders_null_translation() -> None:
    messages = render_messages(TEMPLATE, COURSE, "zh-CN", segment(binding("binary heap", None)))
    assert _payload(messages)["terms"][0]["translation"] is None


def test_overlapping_binding_listed_but_not_marked() -> None:
    seg = segment(binding("complete binary tree", "完全二叉树"), binding("binary tree", "二叉树"))
    payload = _payload(render_messages(TEMPLATE, COURSE, "zh-CN", seg))
    assert payload["text"] == 'A binary heap is a <term n="1">complete binary tree</term>.'
    assert [t["n"] for t in payload["terms"]] == [1, 2]
    # 就地标出的绑定靠标记表示位置；没标出的绑定在术语表里带上位置（码点下标）
    assert "start" not in payload["terms"][0]
    inner = seg.bindings[1]
    assert (payload["terms"][1]["start"], payload["terms"][1]["end"]) == (inner.start, inner.end)


def test_moving_unmarked_binding_changes_messages() -> None:
    """Codex 第 1 轮阻塞②：没标出的绑定换了位置，messages（从而缓存键）也要变。"""
    text = "heap heap"
    outer = binding("heap heap", "堆堆", text=text)
    first = segment(outer, binding("heap", "堆", text=text), text=text)
    second = segment(outer, binding("heap", "堆", text=text, occurrence=1), text=text)
    assert render_messages(TEMPLATE, COURSE, "zh-CN", first) != render_messages(
        TEMPLATE, COURSE, "zh-CN", second
    )


def test_confidence_not_rendered() -> None:
    low = segment(binding("binary heap", "二叉堆", confidence=0.1))
    high = segment(binding("binary heap", "二叉堆", confidence=0.99))
    assert render_messages(TEMPLATE, COURSE, "zh-CN", low) == render_messages(
        TEMPLATE, COURSE, "zh-CN", high
    )


@pytest.mark.parametrize(
    "change",
    [
        lambda s, c: (replace(s, text=TEXT + " "), c),
        lambda s, c: (replace(s, role=SegmentRole.HEADING), c),
        lambda s, c: (s, c.model_copy(update={"course_name": "操作系统"})),
        lambda s, c: (replace(s, bindings=(replace(s.bindings[0], translation="二元堆"),)), c),
        lambda s, c: (replace(s, bindings=(replace(s.bindings[0], term_id="t_other"),)), c),
    ],
    ids=["text", "role", "course", "translation", "term_id"],
)
def test_effective_inputs_change_messages(change: object) -> None:
    seg = segment(binding("binary heap", "二叉堆"))
    changed_seg, changed_course = change(seg, COURSE)  # type: ignore[operator]
    assert render_messages(TEMPLATE, COURSE, "zh-CN", seg) != render_messages(
        TEMPLATE, changed_course, "zh-CN", changed_seg
    )


def test_repair_appends_previous_answer_and_problems() -> None:
    seg = segment(binding("binary heap", "二叉堆"), binding("complete binary tree", "完全二叉树"))
    first = render_messages(TEMPLATE, COURSE, "zh-CN", seg)
    messages = render_repair(TEMPLATE, first, "PREVIOUS", seg, unmatched=(1,))
    assert messages[: len(first)] == first
    assert [m.role for m in messages[len(first) :]] == ["assistant", "user"]
    assert messages[-2].content == "PREVIOUS"
    assert messages[-1].content.startswith("REPAIR json")
    problems = json.loads(messages[-1].content.split("\n", 2)[-1])
    assert problems == {
        "invalid_format": False,
        "unmatched": [
            {"n": 2, "source": "complete binary tree", "translation": "完全二叉树"},
        ],
    }


def test_repair_for_invalid_format() -> None:
    seg = segment(binding("binary heap", "二叉堆"))
    first = render_messages(TEMPLATE, COURSE, "zh-CN", seg)
    messages = render_repair(TEMPLATE, first, "not json", seg, unmatched=None)
    problems = json.loads(messages[-1].content.split("\n", 2)[-1])
    assert problems == {"invalid_format": True, "unmatched": []}
