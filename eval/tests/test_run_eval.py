"""scripts/run-eval.py 的行为测试。

运行：uv run --python 3.12 python -m unittest discover -s eval/tests -v

样例数据在 fixtures/ 下：10 条术语，假模型答对 8 条（正确率 80%）。
答错的两条是 la-0001（线性代数里的 kernel 被译成"内核"）和 ml-0001（moment 被译成"时刻"）。
"""

from __future__ import annotations

import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT = REPO_ROOT / "scripts" / "run-eval.py"
FIXTURES = Path(__file__).resolve().parent / "fixtures"
BENCHMARK = FIXTURES / "terms.sample.jsonl"
PREDICTIONS = FIXTURES / "fake-predictions.sample.jsonl"

SAMPLE_ACCURACY_PCT = 80.0


def run_eval(
    *extra: str, baseline_pct: float | None = None
) -> tuple[subprocess.CompletedProcess[str], str]:
    """用假模型跑一遍样例基准集，返回进程结果和报告正文。"""
    with tempfile.TemporaryDirectory() as tmp:
        report = Path(tmp) / "report.md"
        args = [
            sys.executable,
            str(SCRIPT),
            "--suite",
            "terms",
            "--benchmark",
            str(BENCHMARK),
            "--model",
            "fake",
            "--predictions",
            str(PREDICTIONS),
            "--report",
            str(report),
        ]
        if baseline_pct is not None:
            baseline = Path(tmp) / "baseline.json"
            baseline.write_text(
                json.dumps(
                    {"suite": "terms", "accuracy_pct": baseline_pct, "model": "fake"}
                ),
                encoding="utf-8",
            )
            args += ["--baseline", str(baseline)]
        args += list(extra)
        proc = subprocess.run(
            args,
            capture_output=True,
            text=True,
            encoding="utf-8",
            cwd=REPO_ROOT,
            check=False,
        )
        text = report.read_text(encoding="utf-8") if report.exists() else ""
        return proc, text


class ExitCodeTest(unittest.TestCase):
    """差值低于 -1 个百分点时退出码非 0；正好 -1.0 不算退步。"""

    def test_exit_code_by_delta(self) -> None:
        cases = [
            # (说明, 基线正确率, 期望退出码, 报告里应出现的差值)
            ("与基线持平", 80.0, 0, "+0.00"),
            ("比基线高", 70.0, 0, "+10.00"),
            ("正好下降 1.0 个百分点（边界，不算退步）", 81.0, 0, "-1.00"),
            ("下降 1.5 个百分点", 81.5, 1, "-1.50"),
            ("下降 10 个百分点", 90.0, 1, "-10.00"),
        ]
        for name, baseline_pct, want_code, want_delta in cases:
            with self.subTest(name):
                proc, report = run_eval(baseline_pct=baseline_pct)
                self.assertEqual(proc.returncode, want_code, proc.stderr)
                self.assertIn(want_delta, report)

    def test_no_baseline_passes_and_says_so(self) -> None:
        proc, report = run_eval()
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("无基线", report)

    def test_missing_baseline_file_is_usage_error(self) -> None:
        proc, _ = run_eval("--baseline", str(FIXTURES / "does-not-exist.json"))
        self.assertEqual(proc.returncode, 2)
        # Python 找不到脚本时也返回 2，所以还要确认是脚本自己报的错。
        self.assertIn("does-not-exist.json", proc.stderr)

    def test_invalid_benchmark_is_data_error(self) -> None:
        proc, _ = run_eval("--benchmark", str(FIXTURES / "terms.bad.jsonl"))
        self.assertEqual(proc.returncode, 2)
        self.assertIn("bad-0001", proc.stderr)


class ReportTest(unittest.TestCase):
    """报告是 Markdown，含正确率、与基线的差值和答错条目。"""

    def test_report_contents(self) -> None:
        proc, report = run_eval(baseline_pct=81.5)
        self.assertEqual(proc.returncode, 1, proc.stderr)
        self.assertTrue(report.startswith("# "), "报告应以 Markdown 标题开头")
        self.assertIn("80.00%", report)  # 正确率
        self.assertIn("8 / 10", report)  # 答对 / 总数
        self.assertIn("81.50%", report)  # 基线
        self.assertIn("-1.50", report)  # 差值
        self.assertIn("la-0001", report)  # 答错的条目
        self.assertIn("ml-0001", report)
        self.assertNotIn("os-0001", report)  # 答对的不列出

    def test_report_does_not_leak_accepted_answers(self) -> None:
        # 第 7 节：不能借报告读测试集答案来调提示词，所以答错条目不展示标准译法。
        _, report = run_eval(baseline_pct=80.0)
        self.assertNotIn("零空间", report)
        self.assertNotIn("一阶矩", report)

    def test_report_goes_to_stdout_without_report_path(self) -> None:
        proc = subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                "--suite",
                "terms",
                "--benchmark",
                str(BENCHMARK),
                "--model",
                "fake",
                "--predictions",
                str(PREDICTIONS),
            ],
            capture_output=True,
            check=False,
            text=True,
            encoding="utf-8",
            cwd=REPO_ROOT,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("80.00%", proc.stdout)


def load_module():
    spec = importlib.util.spec_from_file_location("run_eval", SCRIPT)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    sys.modules["run_eval"] = module
    spec.loader.exec_module(module)
    return module


class JudgeTest(unittest.TestCase):
    """判对规则：规范化后与 accepted 中任意一项精确相等。"""

    def test_is_correct(self) -> None:
        run_eval_mod = load_module()
        cases = [
            # (说明, 模型输出, 可接受译法, 期望)
            ("完全一致", "内核", ["内核"], True),
            ("命中第二个可接受译法", "页面", ["页", "页面"], True),
            ("首尾空白", "  堆\n", ["堆"], True),
            ("英文大小写", "cache 行", ["Cache 行"], True),
            ("全角字母", "Ｃａｃｈｅ 行", ["Cache 行"], True),
            ("中间多个空格", "Cache   行", ["Cache 行"], True),
            ("歧义术语译错", "内核", ["核", "零空间"], False),
            ("只是包含不算对", "哈希表结构", ["哈希表"], False),
            ("空输出", "", ["学习率"], False),
        ]
        for name, output, accepted, want in cases:
            with self.subTest(name):
                self.assertEqual(run_eval_mod.is_correct(output, accepted), want)


if __name__ == "__main__":
    unittest.main()
