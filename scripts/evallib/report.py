"""跑评测、判断 85% 门槛、生成 Markdown 报告和逐条基线。

按 AGENTS.md 第 7 节，报告和基线都不展示标准译法（accepted），
免得借报告读测试集答案来调提示词。
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

from evallib.baseline import Baseline, Diff, compare
from evallib.terms import TermItem, TermModel, is_correct

PASS_BAR_PCT = 85


def meets_bar(correct: int, total: int) -> bool:
    """正确率 ≥ 85.00%。用整数比较，正好 85% 不会被浮点误差判成不达标。"""
    return correct * 100 >= PASS_BAR_PCT * total


def accuracy_pct(correct: int, total: int) -> float:
    """向下截断到两位小数：显示值不会高于真实值（84.996% 显示 84.99%，不显示 85.00%）。"""
    return (correct * 10000 // total) / 100


@dataclass(frozen=True)
class Result:
    suite: str
    benchmark: Path
    model_id: str
    prompt_version: str
    items: list[TermItem]
    outputs: dict[str, str]
    failed_ids: frozenset[str]
    baseline: Baseline | None

    @property
    def total(self) -> int:
        return len(self.items)

    @property
    def correct(self) -> int:
        return self.total - len(self.failed_ids)

    @property
    def passed_ids(self) -> frozenset[str]:
        return frozenset(i.id for i in self.items) - self.failed_ids

    @property
    def accuracy_pct(self) -> float:
        return accuracy_pct(self.correct, self.total)

    @property
    def passed(self) -> bool:
        return meets_bar(self.correct, self.total)

    @property
    def delta_pp(self) -> float | None:
        if self.baseline is None:
            return None
        return round(self.accuracy_pct - self.baseline.accuracy_pct, 2)

    @property
    def diff(self) -> Diff | None:
        if self.baseline is None:
            return None
        return compare(self.baseline, self.passed_ids, self.failed_ids)


def evaluate(
    suite: str,
    benchmark: Path,
    items: list[TermItem],
    model: TermModel,
    baseline: Baseline | None,
) -> Result:
    outputs = {item.id: model.translate_term(item) for item in items}
    failed = frozenset(i.id for i in items if not is_correct(outputs[i.id], i.accepted))
    return Result(
        suite=suite,
        benchmark=benchmark,
        model_id=model.model_id,
        prompt_version=model.prompt_version,
        items=items,
        outputs=outputs,
        failed_ids=failed,
        baseline=baseline,
    )


def baseline_record(result: Result) -> dict:
    return {
        "suite": result.suite,
        "accuracy_pct": result.accuracy_pct,
        "passed_ids": sorted(result.passed_ids),
        "failed_ids": sorted(result.failed_ids),
        "model": result.model_id,
        "prompt_version": result.prompt_version,
        "benchmark": result.benchmark.as_posix(),
        "created_at": datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }


# ---------- Markdown ----------


def _cell(text: str) -> str:
    return " ".join(text.split()).replace("|", "\\|") or "（空）"


def _summary(result: Result) -> list[str]:
    if result.baseline is None:
        baseline, delta = "无基线", "—"
    else:
        baseline = f"{result.baseline.accuracy_pct:.2f}%"
        delta = f"{result.delta_pp:+.2f} 个百分点（仅供参考，不影响结论）"
    verdict = (
        f"✅ 通过（≥ {PASS_BAR_PCT}%）" if result.passed else f"❌ 未达 {PASS_BAR_PCT}%，不得合并"
    )
    return [
        f"# 评测报告：{result.suite}",
        "",
        "| 项目 | 值 |",
        "|---|---|",
        f"| 基准集 | `{result.benchmark.as_posix()}` |",
        f"| 模型 | `{result.model_id}` |",
        f"| 提示词版本 | {result.prompt_version} |",
        f"| 时间（UTC） | {datetime.now(UTC).strftime('%Y-%m-%d %H:%M')} |",
        f"| 答对 / 总数 | {result.correct} / {result.total} |",
        f"| 术语译法正确率 | {result.accuracy_pct:.2f}% |",
        f"| 基线 | {baseline} |",
        f"| 与基线的差值 | {delta} |",
        f"| 结论 | {verdict} |",
    ]


def _table(result: Result, ids: frozenset[str], with_output: bool) -> list[str]:
    rows = [i for i in result.items if i.id in ids]
    if not rows:
        return ["无。"]
    if with_output:
        head = ["| id | 课程 | 术语 | 模型输出 |", "|---|---|---|---|"]
        return head + [
            f"| {i.id} | {_cell(i.course)} | {_cell(i.term)} | {_cell(result.outputs[i.id])} |"
            for i in rows
        ]
    head = ["| id | 课程 | 术语 |", "|---|---|---|"]
    return head + [f"| {i.id} | {_cell(i.course)} | {_cell(i.term)} |" for i in rows]


def _diff_sections(result: Result) -> list[str]:
    if result.baseline is None:
        return []
    diff = result.diff
    if diff is None:
        return ["", "> 基线没有逐条结果，无法列出新增失败项。"]
    note = "> 新增失败项不影响退出码，须在 PR 里逐条复核并写明接受或拒绝的理由。"
    return [
        "",
        f"## 新增失败：基线通过、本次失败（{len(diff.new_failures)}）",
        "",
        note,
        "",
        *_table(result, diff.new_failures, with_output=True),
        "",
        f"## 已修复：基线失败、本次通过（{len(diff.fixed)}）",
        "",
        *_table(result, diff.fixed, with_output=False),
        "",
        f"## 基线中没有记录的条目（{len(diff.not_in_baseline)}）",
        "",
        *_table(result, diff.not_in_baseline, with_output=False),
    ]


def render_report(result: Result) -> str:
    lines = [
        *_summary(result),
        *_diff_sections(result),
        "",
        f"## 答错的条目（{len(result.failed_ids)}）",
        "",
        *_table(result, result.failed_ids, with_output=True),
    ]
    return "\n".join(lines) + "\n"
