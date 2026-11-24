# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""对术语翻译基准集跑一个模型，输出 Markdown 报告，并与基线比较。

用法：
    uv run scripts/run-eval.py --suite terms --model fake \\
        --predictions eval/tests/fixtures/fake-predictions.sample.jsonl \\
        --benchmark eval/tests/fixtures/terms.sample.jsonl \\
        --baseline eval/baselines/latest.json --report eval/reports/terms.md

退出码：0 = 通过；1 = 指标比基线下降超过阈值；2 = 用法或数据错误。
格式说明见 eval/README.md。
"""

from __future__ import annotations

import argparse
import json
import sys
import unicodedata
from dataclasses import dataclass, field
from datetime import UTC, datetime
from pathlib import Path
from typing import Protocol

EXIT_OK = 0
EXIT_REGRESSION = 1
EXIT_USAGE = 2

DEFAULT_BENCHMARKS = {"terms": Path("eval/benchmark/terms.jsonl")}
DEFAULT_THRESHOLD_PP = 1.0


class EvalError(Exception):
    """用法或数据错误，对应退出码 2。"""


# ---------- 基准集 ----------


@dataclass(frozen=True)
class TermItem:
    id: str
    term: str
    context: str
    accepted: list[str]
    course: str = ""
    tags: list[str] = field(default_factory=list)


def _require_str(obj: dict, key: str, where: str) -> str:
    value = obj.get(key)
    if not isinstance(value, str) or not value.strip():
        raise EvalError(f"{where}: 字段 {key!r} 必须是非空字符串")
    return value


def load_terms(path: Path) -> list[TermItem]:
    if not path.is_file():
        raise EvalError(f"找不到基准集文件：{path}")
    items: list[TermItem] = []
    seen: set[str] = set()
    for lineno, line in enumerate(
        path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        if not line.strip():
            continue
        where = f"{path}:{lineno}"
        try:
            obj = json.loads(line)
        except json.JSONDecodeError as exc:
            raise EvalError(f"{where}: 不是合法的 JSON（{exc.msg}）") from exc
        if not isinstance(obj, dict):
            raise EvalError(f"{where}: 每行必须是一个 JSON 对象")
        item_id = _require_str(obj, "id", where)
        where = f"{where} ({item_id})"
        if item_id in seen:
            raise EvalError(f"{where}: id 重复")
        seen.add(item_id)
        accepted = obj.get("accepted")
        if (
            not isinstance(accepted, list)
            or not accepted
            or not all(isinstance(a, str) and a.strip() for a in accepted)
        ):
            raise EvalError(f"{where}: 字段 'accepted' 必须是非空的字符串列表")
        tags = obj.get("tags", [])
        if not isinstance(tags, list) or not all(isinstance(t, str) for t in tags):
            raise EvalError(f"{where}: 字段 'tags' 必须是字符串列表")
        course = obj.get("course", "")
        if not isinstance(course, str):
            raise EvalError(f"{where}: 字段 'course' 必须是字符串")
        items.append(
            TermItem(
                id=item_id,
                term=_require_str(obj, "term", where),
                context=_require_str(obj, "context", where),
                accepted=accepted,
                course=course,
                tags=tags,
            )
        )
    if not items:
        raise EvalError(f"基准集为空：{path}")
    return items


# ---------- 判对 ----------


def normalize(text: str) -> str:
    """NFKC（全角转半角）→ 合并空白 → 忽略英文大小写。"""
    text = unicodedata.normalize("NFKC", text)
    return " ".join(text.split()).casefold()


def is_correct(output: str, accepted: list[str]) -> bool:
    got = normalize(output)
    return bool(got) and any(got == normalize(a) for a in accepted)


# ---------- 模型 ----------


class TermModel(Protocol):
    model_id: str
    prompt_version: str

    def translate_term(self, item: TermItem) -> str: ...


class FakeModel:
    """从预测文件读答案的假模型，用来测试评测流程本身。

    预测文件每行：{"id": "...", "output": "..."}；缺失的 id 视为空输出（判错）。
    """

    prompt_version = "—"

    def __init__(self, predictions: Path) -> None:
        if not predictions.is_file():
            raise EvalError(f"找不到预测文件：{predictions}")
        self.model_id = f"fake:{predictions.name}"
        self._answers: dict[str, str] = {}
        for lineno, line in enumerate(
            predictions.read_text(encoding="utf-8").splitlines(), start=1
        ):
            if not line.strip():
                continue
            try:
                obj = json.loads(line)
            except json.JSONDecodeError as exc:
                raise EvalError(
                    f"{predictions}:{lineno}: 不是合法的 JSON（{exc.msg}）"
                ) from exc
            if (
                not isinstance(obj, dict)
                or not isinstance(obj.get("id"), str)
                or not isinstance(obj.get("output"), str)
            ):
                raise EvalError(
                    f"{predictions}:{lineno}: 需要字符串字段 'id' 和 'output'"
                )
            self._answers[obj["id"]] = obj["output"]

    def translate_term(self, item: TermItem) -> str:
        return self._answers.get(item.id, "")


def build_model(name: str, args: argparse.Namespace) -> TermModel:
    if name == "fake":
        if args.predictions is None:
            raise EvalError("--model fake 需要同时给出 --predictions")
        return FakeModel(args.predictions)
    raise EvalError(f"未知模型 {name!r}；目前只支持：fake")


# ---------- 基线 ----------


def load_baseline(path: Path, suite: str) -> float:
    if not path.is_file():
        raise EvalError(f"找不到基线文件：{path}")
    try:
        obj = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise EvalError(f"{path}: 不是合法的 JSON（{exc.msg}）") from exc
    if not isinstance(obj, dict) or obj.get("suite") != suite:
        raise EvalError(f"{path}: 基线的 suite 必须是 {suite!r}")
    value = obj.get("accuracy_pct")
    if (
        isinstance(value, bool)
        or not isinstance(value, (int, float))
        or not 0 <= value <= 100
    ):
        raise EvalError(f"{path}: 'accuracy_pct' 必须是 0–100 之间的数")
    return float(value)


# ---------- 评测与报告 ----------


@dataclass(frozen=True)
class Result:
    suite: str
    benchmark: Path
    model_id: str
    prompt_version: str
    total: int
    correct: int
    wrong: list[tuple[TermItem, str]]
    baseline_pct: float | None
    threshold_pp: float

    @property
    def accuracy_pct(self) -> float:
        # 先四舍五入到 2 位小数再比较，避免 80.0 - 81.0 算出 -1.0000000000000009 这类浮点误差。
        return round(self.correct * 100 / self.total, 2)

    @property
    def delta_pp(self) -> float | None:
        if self.baseline_pct is None:
            return None
        return round(self.accuracy_pct - self.baseline_pct, 2)

    @property
    def regressed(self) -> bool:
        delta = self.delta_pp
        return delta is not None and delta < -self.threshold_pp


def evaluate(
    suite: str,
    benchmark: Path,
    items: list[TermItem],
    model: TermModel,
    baseline_pct: float | None,
    threshold_pp: float,
) -> Result:
    wrong: list[tuple[TermItem, str]] = []
    for item in items:
        output = model.translate_term(item)
        if not is_correct(output, item.accepted):
            wrong.append((item, output))
    return Result(
        suite=suite,
        benchmark=benchmark,
        model_id=model.model_id,
        prompt_version=model.prompt_version,
        total=len(items),
        correct=len(items) - len(wrong),
        wrong=wrong,
        baseline_pct=baseline_pct,
        threshold_pp=threshold_pp,
    )


def _cell(text: str) -> str:
    return " ".join(text.split()).replace("|", "\\|") or "（空）"


def render_report(result: Result) -> str:
    if result.delta_pp is None:
        baseline = "无基线"
        delta = "—"
        verdict = "✅ 通过（无基线，未做比较）"
    else:
        baseline = f"{result.baseline_pct:.2f}%"
        delta = f"{result.delta_pp:+.2f} 个百分点"
        verdict = (
            f"❌ 退步：下降超过 {result.threshold_pp:g} 个百分点，不得合并"
            if result.regressed
            else "✅ 通过"
        )
    lines = [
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
        "",
        f"## 答错的条目（{len(result.wrong)}）",
        "",
    ]
    if result.wrong:
        # 按 AGENTS.md 第 7 节，不展示标准译法，避免借报告读测试集答案调提示词。
        lines += ["| id | 课程 | 术语 | 模型输出 |", "|---|---|---|---|"]
        lines += [
            f"| {item.id} | {_cell(item.course)} | {_cell(item.term)} | {_cell(output)} |"
            for item, output in result.wrong
        ]
    else:
        lines.append("无。")
    return "\n".join(lines) + "\n"


# ---------- 命令行 ----------


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="跑评测基准集，输出 Markdown 报告并与基线比较。"
    )
    parser.add_argument(
        "--suite", required=True, choices=sorted(DEFAULT_BENCHMARKS), help="基准子集"
    )
    parser.add_argument("--model", required=True, help="模型名；目前只支持 fake")
    parser.add_argument("--predictions", type=Path, help="fake 模型的预测文件（JSONL）")
    parser.add_argument(
        "--benchmark", type=Path, help="基准集文件，默认 eval/benchmark/<suite>.jsonl"
    )
    parser.add_argument("--baseline", type=Path, help="基线 JSON；不给则只报告、不比较")
    parser.add_argument(
        "--report", type=Path, help="报告输出路径；不给则打印到标准输出"
    )
    parser.add_argument(
        "--threshold",
        type=float,
        default=DEFAULT_THRESHOLD_PP,
        help="允许的最大下降（百分点），默认 1.0；下降超过它退出码为 1",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    args = parse_args(argv)
    try:
        benchmark = args.benchmark or DEFAULT_BENCHMARKS[args.suite]
        items = load_terms(benchmark)
        model = build_model(args.model, args)
        baseline_pct = (
            load_baseline(args.baseline, args.suite) if args.baseline else None
        )
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return EXIT_USAGE

    result = evaluate(args.suite, benchmark, items, model, baseline_pct, args.threshold)
    report = render_report(result)
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(report, encoding="utf-8")
        delta = "无基线" if result.delta_pp is None else f"{result.delta_pp:+.2f}pp"
        print(f"{result.suite}: {result.accuracy_pct:.2f}%（{delta}）→ {args.report}")
    else:
        sys.stdout.write(report)
    return EXIT_REGRESSION if result.regressed else EXIT_OK


if __name__ == "__main__":
    sys.exit(main())
