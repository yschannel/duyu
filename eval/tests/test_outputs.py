"""输出文件的安全性：一次只写一个文件，不能覆盖输入，写失败时不破坏旧文件。

背景：Codex 前两轮审查发现，同时写报告和基线时，两个文件无法一起原子替换
（第二个失败时第一个已被替换），Windows 上末尾带点或空格的路径还能让两个输出指向同一个文件。
所以改为 --report 与 --write-baseline 互斥：一条命令只写一个文件。
"""

from __future__ import annotations

import json
import os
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

    def test_report_and_write_baseline_are_exclusive(self) -> None:
        out = self.tmp / "out.json"
        cases = [
            # (说明, --report, --write-baseline)
            ("不同路径", self.tmp / "r.md", out),
            ("同一路径", out, out),
            ("Windows 末尾加点", out, Path(f"{out}.")),
            ("Windows 末尾加空格", out, Path(f"{out} ")),
        ]
        for name, report, write in cases:
            with self.subTest(name):
                proc, _ = run_eval(
                    "--write-baseline", str(write), benchmark=TWENTY, predictions=PRED_17,
                    report_path=report,
                )  # fmt: skip
                self.assert_usage_error(proc)
                self.assertIn("--write-baseline", proc.stderr)
                self.assertEqual(list(self.tmp.iterdir()), [], "出错时不应写出任何文件")

    def test_output_must_not_hit_inputs(self) -> None:
        bench = self.copy("terms.twenty.jsonl")
        pred = self.copy("fake-predictions.twenty-17.jsonl")
        base = self.copy("baseline.twenty.json")
        cases = [
            # (说明, 额外参数, --report)
            ("写基线到基准集", ["--write-baseline", str(bench)], None),
            ("写基线到预测文件", ["--write-baseline", str(pred)], None),
            ("报告写到基线", ["--baseline", str(base)], base),
            ("报告写到基准集", [], bench),
        ]
        if os.name == "nt":
            # 只有 Windows 会去掉路径末尾的点和空格；Linux 上它们是另一个合法文件名。
            cases += [
                ("写基线到基准集（末尾加点）", ["--write-baseline", f"{bench}."], None),
                ("报告写到预测文件（末尾加空格）", [], Path(f"{pred} ")),
            ]
        snapshot = [(p, p.read_bytes()) for p in (bench, pred, base)]
        names = sorted(p.name for p in self.tmp.iterdir())
        for name, extra, report in cases:
            with self.subTest(name):
                proc, _ = run_eval(*extra, benchmark=bench, predictions=pred, report_path=report)
                self.assert_usage_error(proc, *snapshot)
                self.assertEqual(sorted(p.name for p in self.tmp.iterdir()), names, "不应多出文件")

    def test_baseline_may_be_updated_in_place(self) -> None:
        base = self.copy("baseline.twenty.json")
        proc, _ = run_eval(
            "--write-baseline", str(base), benchmark=TWENTY, predictions=PRED_17,
            baseline=base, report_path=None,
        )  # fmt: skip
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("新增失败 1", proc.stdout)  # 和旧基线比出 t-0018
        self.assertNotIn("# 评测报告", proc.stdout, "写基线时不出报告")
        data = json.loads(base.read_text(encoding="utf-8"))
        self.assertEqual(data["failed_ids"], ["t-0018", "t-0019", "t-0020"])

    def test_report_into_directory_is_error(self) -> None:
        report_dir = self.tmp / "is-a-dir"
        report_dir.mkdir()
        proc, _ = run_eval(benchmark=TWENTY, predictions=PRED_17, report_path=report_dir)
        self.assert_usage_error(proc)
        self.assertEqual(list(report_dir.iterdir()), [])

    def test_unencodable_id_keeps_old_files(self) -> None:
        base = self.copy("baseline.sample.json")
        report = self.copy("baseline.twenty.json")  # 当作一份已有的旧报告
        before = [(base, base.read_bytes()), (report, report.read_bytes())]
        surrogate = {
            "benchmark": FIXTURES / "terms.surrogate.jsonl",
            "predictions": FIXTURES / "fake-predictions.surrogate.jsonl",
        }
        cases = [
            ("写基线", ["--write-baseline", str(base)], None),
            ("写报告", [], report),
            ("报告打印到标准输出", [], None),
        ]
        for name, extra, report_path in cases:
            with self.subTest(name):
                proc, _ = run_eval(*extra, **surrogate, report_path=report_path)
                self.assert_usage_error(proc, *before)


if __name__ == "__main__":
    unittest.main()
