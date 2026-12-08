# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""对术语翻译基准集跑一个模型，输出 Markdown 报告，并与基线逐条比较；
`--suite extract` 对段落标注集算术语抽取的 F1（T-14，不支持基线）。

用法：
    uv run scripts/run-eval.py --suite terms --model fake \\
        --predictions eval/tests/fixtures/fake-predictions.sample.jsonl \\
        --benchmark eval/tests/fixtures/terms.sample.jsonl \\
        --baseline eval/tests/fixtures/baseline.sample.json \\
        --report eval/reports/terms.md

退出码：0 = 正确率 ≥ 85%（extract：精确匹配 F1 ≥ 0.75）；1 = 未达到；2 = 用法或数据错误。
新增失败项（基线通过、本次失败）只列在报告里，不影响退出码。
实现在 scripts/evallib/，格式说明见 eval/README.md。
"""

from __future__ import annotations

import argparse
import contextlib
import os
import sys
from pathlib import Path

from evallib.baseline import Baseline, baseline_text, load_baseline
from evallib.extract import load_predictions, load_segments, render_extract_report, score
from evallib.output import atomic_write, check_output_paths, encode
from evallib.report import Result, baseline_record, evaluate, render_report
from evallib.terms import EvalError, FakeModel, TermModel, load_terms

EXIT_OK = 0
EXIT_BELOW_BAR = 1
EXIT_USAGE = 2  # 用法、数据或写入错误；argparse 遇到未知参数时也返回 2

DEFAULT_BENCHMARKS = {
    "terms": Path("eval/benchmark/terms.jsonl"),
    "extract": Path("eval/benchmark/extract-segments.jsonl"),
}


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
    # 一条命令只写一个文件：两个文件无法一起原子替换（Codex 第二轮审查），所以两者互斥。
    out = parser.add_mutually_exclusive_group()
    out.add_argument("--report", type=Path, help="报告输出路径；不给则打印到标准输出")
    out.add_argument(
        "--write-baseline",
        type=Path,
        help="把本次逐条结果写成新格式的基线 JSON（只写基线、不出报告；不能和 --report 同时用）",
    )
    return parser.parse_args(argv)


def run(args: argparse.Namespace) -> Result:
    benchmark = args.benchmark or DEFAULT_BENCHMARKS[args.suite]
    check_output_paths(
        inputs={
            "--benchmark": benchmark,
            "--predictions": args.predictions,
            "--baseline": args.baseline,
        },
        outputs={"--report": args.report, "--write-baseline": args.write_baseline},
    )
    items = load_terms(benchmark)
    model = build_model(args.model, args)
    baseline: Baseline | None = load_baseline(args.baseline, args.suite) if args.baseline else None
    return evaluate(args.suite, benchmark, items, model, baseline)


def run_extract(args: argparse.Namespace) -> bool:
    """术语抽取：只支持 fake 模型（预测由 evallib/predict_extract.py 生成），不支持基线。"""
    if args.baseline or args.write_baseline:
        raise EvalError("--suite extract 不支持 --baseline / --write-baseline")
    if args.model != "fake" or args.predictions is None:
        raise EvalError("--suite extract 只支持 --model fake，并且要给出 --predictions")
    benchmark = args.benchmark or DEFAULT_BENCHMARKS["extract"]
    check_output_paths(
        inputs={"--benchmark": benchmark, "--predictions": args.predictions},
        outputs={"--report": args.report},
    )
    items = load_segments(benchmark)
    result = score(items, load_predictions(args.predictions, items), benchmark)
    report = encode(render_extract_report(result), "报告")
    if args.report:
        atomic_write(args.report, report)
        print(f"extract: F1 {result.f1:.4f} → {args.report}", flush=True)
    else:
        sys.stdout.flush()
        sys.stdout.buffer.write(report)
        sys.stdout.buffer.flush()
    return result.passed


def emit(result: Result, args: argparse.Namespace) -> None:
    """只产出一样东西：基线文件、报告文件或标准输出上的报告。先编码，再原子写入。"""
    if args.write_baseline:
        atomic_write(args.write_baseline, encode(baseline_text(baseline_record(result)), "基线"))
        summarize(result, args.write_baseline)
        return
    report = encode(render_report(result), "报告")
    if args.report:
        atomic_write(args.report, report)
        summarize(result, args.report)
        return
    try:
        sys.stdout.flush()
        sys.stdout.buffer.write(report)
        sys.stdout.buffer.flush()
    except OSError as exc:
        _discard_stdout()
        raise EvalError(
            f"报告没有完整输出到标准输出（读端可能已关闭）：{exc.strerror or exc}"
        ) from exc


def summarize(result: Result, target: Path) -> None:
    """文件已经写好之后才打印的一行摘要；打印失败不影响已写入的文件。"""
    diff = result.diff
    new = "—" if diff is None else str(len(diff.new_failures))
    try:
        # 显式刷新：管道默认是块缓冲，不刷新的话错误要到解释器退出时才出现（退出码 120）。
        print(f"{result.suite}: {result.accuracy_pct:.2f}%，新增失败 {new} → {target}", flush=True)
    except OSError as exc:
        _discard_stdout()
        raise EvalError(
            f"{target} 已写入，但摘要没能输出到标准输出（读端可能已关闭）：{exc.strerror or exc}"
        ) from exc


def _discard_stdout() -> None:
    """标准输出写不进去时改接空设备：缓冲里剩下的内容在解释器退出时还会再刷新一次，
    不改接的话那次刷新也失败，Python 会把退出码改成 120，盖掉本脚本的退出码 2。"""
    with contextlib.suppress(OSError, ValueError):
        devnull = os.open(os.devnull, os.O_WRONLY)
        try:
            os.dup2(devnull, sys.stdout.fileno())
        finally:
            os.close(devnull)


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            # 错误信息里可能带有坏 id（如孤立代理项），用转义输出，不能让打印本身崩溃。
            stream.reconfigure(encoding="utf-8", errors="backslashreplace")
    args = parse_args(argv)
    if args.suite == "extract":
        try:
            return EXIT_OK if run_extract(args) else EXIT_BELOW_BAR
        except EvalError as exc:
            print(f"错误：{exc}", file=sys.stderr)
            return EXIT_USAGE
    try:
        result = run(args)
        emit(result, args)
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return EXIT_USAGE
    return EXIT_OK if result.passed else EXIT_BELOW_BAR


if __name__ == "__main__":
    sys.exit(main())
