# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""对术语翻译基准集跑一个模型，输出 Markdown 报告，并与基线逐条比较。

用法：
    uv run scripts/run-eval.py --suite terms --model fake \\
        --predictions eval/tests/fixtures/fake-predictions.sample.jsonl \\
        --benchmark eval/tests/fixtures/terms.sample.jsonl \\
        --baseline eval/tests/fixtures/baseline.sample.json \\
        --report eval/reports/terms.md

退出码：0 = 正确率 ≥ 85%；1 = 正确率 < 85%；2 = 用法或数据错误。
新增失败项（基线通过、本次失败）只列在报告里，不影响退出码。
实现在 scripts/evallib/，格式说明见 eval/README.md。
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from evallib.baseline import Baseline, load_baseline, write_baseline
from evallib.report import Result, baseline_record, evaluate, render_report
from evallib.terms import EvalError, FakeModel, TermModel, load_terms

EXIT_OK = 0
EXIT_BELOW_BAR = 1
EXIT_USAGE = 2  # argparse 遇到未知参数时也返回 2

DEFAULT_BENCHMARKS = {"terms": Path("eval/benchmark/terms.jsonl")}


def build_model(name: str, args: argparse.Namespace) -> TermModel:
    if name == "fake":
        if args.predictions is None:
            raise EvalError("--model fake 需要同时给出 --predictions")
        return FakeModel(args.predictions)
    raise EvalError(f"未知模型 {name!r}；目前只支持：fake")


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="跑评测基准集，输出 Markdown 报告并与基线逐条比较。"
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
    parser.add_argument("--report", type=Path, help="报告输出路径；不给则打印到标准输出")
    parser.add_argument("--write-baseline", type=Path, help="把本次逐条结果写成新格式的基线 JSON")
    return parser.parse_args(argv)


def run(args: argparse.Namespace) -> Result:
    benchmark = args.benchmark or DEFAULT_BENCHMARKS[args.suite]
    items = load_terms(benchmark)
    model = build_model(args.model, args)
    baseline: Baseline | None = load_baseline(args.baseline, args.suite) if args.baseline else None
    return evaluate(args.suite, benchmark, items, model, baseline)


def emit(result: Result, args: argparse.Namespace) -> None:
    report = render_report(result)
    if args.write_baseline:
        write_baseline(args.write_baseline, baseline_record(result))
    if not args.report:
        sys.stdout.write(report)
        return
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(report, encoding="utf-8")
    diff = result.diff
    new = "—" if diff is None else str(len(diff.new_failures))
    print(f"{result.suite}: {result.accuracy_pct:.2f}%，新增失败 {new} → {args.report}")


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    args = parse_args(argv)
    try:
        result = run(args)
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return EXIT_USAGE
    emit(result, args)
    return EXIT_OK if result.passed else EXIT_BELOW_BAR


if __name__ == "__main__":
    sys.exit(main())
