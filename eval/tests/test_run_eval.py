"""scripts/run-eval.py 的端到端行为测试（子进程运行脚本）。

运行：uv run --no-project --python 3.12 python -m unittest discover -s eval/tests -v

样例数据全部是 fixtures/ 下的合成数据，不是基准集：
- terms.sample.jsonl：10 条，假模型答对 8 条（80%），答错 la-0001、ml-0001。
- terms.twenty.jsonl：20 条合成术语，用来构造 85.00% 边界（17/20）。
"""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT = REPO_ROOT / "scripts" / "run-eval.py"
FIXTURES = Path(__file__).resolve().parent / "fixtures"
SAMPLE = FIXTURES / "terms.sample.jsonl"
SAMPLE_PRED = FIXTURES / "fake-predictions.sample.jsonl"
TWENTY = FIXTURES / "terms.twenty.jsonl"

AUTO = "auto"
NEW_FAILURES = "## 新增失败"
FIXED = "## 已修复"


def run_eval(
    *extra: str,
    benchmark: Path = SAMPLE,
    predictions: Path = SAMPLE_PRED,
    baseline: Path | None = None,
    report_path: Path | str | None = AUTO,
    timeout: float | None = None,
) -> tuple[subprocess.CompletedProcess[str], str]:
    """用假模型跑一遍，返回进程结果和报告正文。

    report_path 默认写到临时目录；给 None 则不传 --report（报告进标准输出）。
    timeout 秒内没结束时抛 subprocess.TimeoutExpired（子进程已被杀掉）。
    """
    with tempfile.TemporaryDirectory() as tmp:
        report = Path(tmp) / "report.md" if report_path == AUTO else report_path
        args = [
            sys.executable,
            str(SCRIPT),
            "--suite",
            "terms",
            "--benchmark",
            str(benchmark),
            "--model",
            "fake",
            "--predictions",
            str(predictions),
        ]
        if report is not None:
            args += ["--report", str(report)]
        if baseline is not None:
            args += ["--baseline", str(baseline)]
        args += list(extra)
        proc = subprocess.run(
            args,
            capture_output=True,
            text=True,
            encoding="utf-8",
            cwd=REPO_ROOT,
            check=False,
            timeout=timeout,
        )
        text = report.read_text(encoding="utf-8") if report and report.is_file() else ""
        return proc, text


def base(name: str) -> list[str]:
    return ["--baseline", str(FIXTURES / name)]


def section(report: str, heading: str) -> str:
    """取出以 heading 开头的二级标题下的正文（到下一个二级标题为止）。"""
    start = report.find(heading)
    if start < 0:
        return ""
    end = report.find("\n## ", start + 1)
    return report[start:] if end < 0 else report[start:end]


class ExitCodeTest(unittest.TestCase):
    """正确率 ≥ 85% 退出码 0，< 85% 为 1；与基线的差值不影响退出码。"""

    def test_exit_code_by_accuracy(self) -> None:
        cases = [
            # (说明, 基准集, 预测, 基线, 期望退出码, 报告里应出现的正确率)
            ("17/20 正好 85.00%", TWENTY, "twenty-17", None, 0, "85.00%"),
            ("16/20 = 80%", TWENTY, "twenty-16", None, 1, "80.00%"),
            ("20/20 = 100%", TWENTY, "twenty-20", None, 0, "100.00%"),
            ("样例 8/10 = 80%", SAMPLE, "sample", None, 1, "80.00%"),
            (
                "85% 达标，比 100% 基线低 15 个百分点也通过",
                TWENTY,
                "twenty-17",
                FIXTURES / "baseline.legacy-100.json",
                0,
                "-15.00",
            ),
            (
                "比旧基线高也不救 80%",
                SAMPLE,
                "sample",
                FIXTURES / "baseline.legacy.json",
                1,
                "80.00%",
            ),
        ]
        for name, bench, pred, base, want_code, want_pct in cases:
            with self.subTest(name):
                proc, report = run_eval(
                    benchmark=bench,
                    predictions=FIXTURES / f"fake-predictions.{pred}.jsonl",
                    baseline=base,
                )
                self.assertEqual(proc.returncode, want_code, proc.stderr)
                self.assertIn(want_pct, report)

    def test_new_failures_do_not_change_exit_code(self) -> None:
        # 85% 通过，但 t-0018 基线通过、本次失败：照样退出码 0，只在报告里列出。
        proc, report = run_eval(
            benchmark=TWENTY,
            predictions=FIXTURES / "fake-predictions.twenty-17.jsonl",
            baseline=FIXTURES / "baseline.twenty.json",
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("t-0018", section(report, NEW_FAILURES))

    def test_usage_and_data_errors_exit_2(self) -> None:
        cases = [
            # (说明, 额外参数, stderr 里应出现的内容)
            ("基线文件不存在", base("nope.json"), "nope.json"),
            ("基准集坏行", ["--benchmark", str(FIXTURES / "terms.bad.jsonl")], "bad-0001"),
            ("基线不是合法 JSON", base("baseline.bad-json.json"), "bad-json"),
            ("基线两个列表有交集", base("baseline.bad-overlap.json"), "os-0001"),
            ("failed_ids 不是列表", base("baseline.bad-type.json"), "failed_ids"),
            ("只给了一个列表", base("baseline.bad-one-list.json"), "passed_ids"),
            ("列表里 id 重复", base("baseline.bad-duplicate.json"), "os-0001"),
            ("基线 suite 不一致", base("baseline.bad-suite.json"), "suite"),
            ("--threshold 已删除", ["--threshold", "1.0"], "--threshold"),
            ("基准集不是 UTF-8", ["--benchmark", str(FIXTURES / "terms.bad-utf8.jsonl")], "UTF-8"),
            ("基线数字超长", base("baseline.bad-bigint.json"), "bad-bigint"),
            ("逐条基线正确率与列表不符", base("baseline.bad-accuracy.json"), "accuracy_pct"),
            ("逐条基线两个列表都为空", base("baseline.bad-empty.json"), "为空"),
            ("正确率比列表算出的高 0.02", base("baseline.twenty-8502.json"), "85.02"),
        ]
        for name, extra, want_err in cases:
            with self.subTest(name):
                proc, report = run_eval(*extra)
                self.assertEqual(proc.returncode, 2, proc.stderr)
                self.assertIn(want_err, proc.stderr)
                self.assertEqual(report, "", "数据错误时不应写出报告")
                self.assertNotIn("Traceback", proc.stderr)


class BaselineDiffTest(unittest.TestCase):
    """逐条基线：列出新增失败和已修复；基线里没有的条目不算新增失败。"""

    def setUp(self) -> None:
        # baseline.sample.json：la-0001 基线通过（本次失败 → 新增失败），
        # ds-0002 基线失败（本次通过 → 已修复），ml-0001 基线没有记录（本次失败，不算新增）。
        self.proc, self.report = run_eval(baseline=FIXTURES / "baseline.sample.json")

    def test_new_failure_listed_with_output(self) -> None:
        new = section(self.report, NEW_FAILURES)
        self.assertIn("la-0001", new)
        self.assertIn("内核", new)  # 模型输出
        self.assertNotIn("ml-0001", new)  # 基线没有记录的不算新增
        self.assertNotIn("os-0001", new)  # 一直通过的不列

    def test_fixed_listed(self) -> None:
        fixed = section(self.report, FIXED)
        self.assertIn("ds-0002", fixed)
        self.assertNotIn("la-0001", fixed)

    def test_items_missing_from_baseline_reported(self) -> None:
        self.assertIn("ml-0001", section(self.report, "## 基线中没有记录的条目"))

    def test_legacy_baseline_still_readable(self) -> None:
        proc, report = run_eval(baseline=FIXTURES / "baseline.legacy.json")
        self.assertEqual(proc.returncode, 1, proc.stderr)
        self.assertIn("81.50%", report)
        self.assertIn("-1.50", report)
        self.assertIn("基线没有逐条结果，无法列出新增失败项", report)

    def test_accuracy_off_by_exactly_001_is_accepted(self) -> None:
        # 17/20 = 85.00，基线写 85.01：正好差 0.01，属于两位小数取整误差，应当接受。
        proc, report = run_eval(baseline=FIXTURES / "baseline.twenty-8501.json")
        self.assertEqual(proc.returncode, 1, proc.stderr)  # 样例本身 80%
        self.assertIn("85.01%", report)

    def test_no_baseline(self) -> None:
        proc, report = run_eval()
        self.assertEqual(proc.returncode, 1, proc.stderr)
        self.assertIn("无基线", report)
        self.assertEqual(section(report, NEW_FAILURES), "")


class ReportTest(unittest.TestCase):
    """报告是 Markdown，含正确率、答对数和答错条目，不泄露标准译法。"""

    def test_report_contents(self) -> None:
        _, report = run_eval()
        self.assertTrue(report.startswith("# "), "报告应以 Markdown 标题开头")
        self.assertIn("8 / 10", report)
        wrong = section(report, "## 答错的条目")
        self.assertIn("la-0001", wrong)
        self.assertIn("ml-0001", wrong)
        self.assertNotIn("os-0001", wrong)

    def test_report_does_not_leak_accepted_answers(self) -> None:
        # 第 7 节：任何一节都不能展示标准译法，包括新增失败和已修复。
        _, report = run_eval(baseline=FIXTURES / "baseline.sample.json")
        for answer in ("零空间", "一阶矩", "哈希表"):
            with self.subTest(answer):
                self.assertNotIn(answer, report)

    def test_report_goes_to_stdout_without_report_path(self) -> None:
        args = [sys.executable, str(SCRIPT), "--suite", "terms", "--model", "fake"]
        args += ["--benchmark", str(TWENTY)]
        args += ["--predictions", str(FIXTURES / "fake-predictions.twenty-20.jsonl")]
        proc = subprocess.run(
            args,
            capture_output=True,
            check=False,
            text=True,
            encoding="utf-8",
            cwd=REPO_ROOT,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("100.00%", proc.stdout)


class WriteBaselineTest(unittest.TestCase):
    """--write-baseline 写出逐条基线；拿它再跑一次没有新增失败、没有已修复。"""

    def test_round_trip(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "nested" / "baseline.json"
            proc, _ = run_eval("--write-baseline", str(out), report_path=None)
            self.assertEqual(proc.returncode, 1, proc.stderr)  # 80% 仍然不达标
            data = json.loads(out.read_text(encoding="utf-8"))
            self.assertEqual(data["suite"], "terms")
            self.assertEqual(data["accuracy_pct"], 80.0)
            self.assertEqual(sorted(data["failed_ids"]), ["la-0001", "ml-0001"])
            self.assertEqual(len(data["passed_ids"]), 8)
            self.assertNotIn("accepted", json.dumps(data, ensure_ascii=False))

            proc, report = run_eval(baseline=out)
            self.assertEqual(proc.returncode, 1, proc.stderr)
            self.assertIn("+0.00", report)
            self.assertNotIn("la-0001", section(report, NEW_FAILURES))
            self.assertNotIn("la-0001", section(report, FIXED))


if __name__ == "__main__":
    unittest.main()
