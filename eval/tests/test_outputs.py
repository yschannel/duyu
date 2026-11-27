"""输出文件的安全性：不能覆盖输入、不能互相覆盖、写失败时不破坏旧基线。

背景：Codex 第一轮审查发现 --write-baseline 能覆盖基准集，--report 与 --write-baseline
同路径会互相覆盖，编码失败或报告写入失败时旧基线已经被截断或替换。
"""

from __future__ import annotations

import json
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

from test_run_eval import FIXTURES, TWENTY, run_eval

PRED_17 = FIXTURES / "fake-predictions.twenty-17.jsonl"


class OutputSafetyTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def copy(self, name: str) -> Path:
        dst = self.tmp / name
        shutil.copyfile(FIXTURES / name, dst)
        return dst

    def assert_usage_error(
        self, proc: subprocess.CompletedProcess[str], *untouched: tuple[Path, bytes]
    ) -> None:
        self.assertEqual(proc.returncode, 2, proc.stderr)
        self.assertNotIn("Traceback", proc.stderr)
        for path, before in untouched:
            self.assertEqual(path.read_bytes(), before, f"{path.name} 被改动了")

    def test_output_paths_must_not_hit_inputs_or_each_other(self) -> None:
        bench = self.copy("terms.twenty.jsonl")
        pred = self.copy("fake-predictions.twenty-17.jsonl")
        base = self.copy("baseline.twenty.json")
        out = self.tmp / "out.md"
        cases = [
            # (说明, 额外参数)
            ("写基线到基准集", ["--write-baseline", str(bench)]),
            ("写基线到预测文件", ["--write-baseline", str(pred)]),
            ("报告写到基线", ["--baseline", str(base), "--write-baseline", str(out)]),
            ("报告写到基准集", []),
            ("报告与写基线同路径", ["--write-baseline", str(out)]),
        ]
        reports = [out, out, base, bench, out]
        snapshot = [(p, p.read_bytes()) for p in (bench, pred, base)]
        for (name, extra), report in zip(cases, reports, strict=True):
            with self.subTest(name):
                proc, _ = run_eval(
                    *extra,
                    benchmark=bench,
                    predictions=pred,
                    report_path=report,
                )
                self.assert_usage_error(proc, *snapshot)
                self.assertFalse(out.exists(), "出错时不应写出任何文件")

    def test_baseline_may_be_updated_in_place(self) -> None:
        base = self.copy("baseline.twenty.json")
        proc, report = run_eval(
            "--write-baseline",
            str(base),
            benchmark=TWENTY,
            predictions=PRED_17,
            baseline=base,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("t-0018", report)  # 和旧基线比出的新增失败
        data = json.loads(base.read_text(encoding="utf-8"))
        self.assertEqual(data["failed_ids"], ["t-0018", "t-0019", "t-0020"])

    def test_report_failure_keeps_old_baseline(self) -> None:
        base = self.copy("baseline.twenty.json")
        before = base.read_bytes()
        report_dir = self.tmp / "is-a-dir"
        report_dir.mkdir()
        proc, _ = run_eval(
            "--write-baseline",
            str(base),
            benchmark=TWENTY,
            predictions=FIXTURES / "fake-predictions.twenty-16.jsonl",
            baseline=base,
            report_path=report_dir,
        )
        self.assert_usage_error(proc, (base, before))

    def test_unencodable_id_keeps_old_baseline(self) -> None:
        base = self.copy("baseline.sample.json")
        before = base.read_bytes()
        surrogate = {
            "benchmark": FIXTURES / "terms.surrogate.jsonl",
            "predictions": FIXTURES / "fake-predictions.surrogate.jsonl",
        }
        with self.subTest("写报告和基线"):
            proc, _ = run_eval("--write-baseline", str(base), **surrogate)
            self.assert_usage_error(proc, (base, before))
        with self.subTest("报告打印到标准输出"):
            proc, _ = run_eval(**surrogate, report_path=None)
            self.assert_usage_error(proc)


if __name__ == "__main__":
    unittest.main()
