"""run-eval.py 在异常 I/O 和大输入下的行为（T-09a，T-07 Codex 第三轮转入的 4 条）。

1. 标准输出读端提前关闭：退出码确定为 2，不因解释器退出时再次刷新失败而变成 120；
   写文件模式提示"已写入"，打印到标准输出的模式不提示"已写入"。
2. 路径别名：符号链接加 `..`、硬链接都不能借来覆盖输入；合法的输出不被误拒。
3. 原子写入失败且临时文件删不掉时，报原来的错误，并给出残留临时文件的路径。
4. 1 万条基准的 CLI 端到端：84.99% / 85.00% / 100% 的退出码、报告条目数和耗时。

T-09 补的 4 条（T-09a Codex 第 1 轮）：替换前 KeyboardInterrupt 的清理成功 / 失败、
临时文件建在解析后的目录、`_discard_stdout` 失败时关掉空设备描述符、万条用例子进程超时。
"""

from __future__ import annotations

import contextlib
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

from test_run_eval import FIXTURES, REPO_ROOT, SCRIPT, TWENTY, run_eval

SCRIPTS = REPO_ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.output import atomic_write  # noqa: E402
from evallib.terms import EvalError  # noqa: E402

PRED_17 = FIXTURES / "fake-predictions.twenty-17.jsonl"


def eval_args(benchmark: Path, predictions: Path, *extra: str) -> list[str]:
    return [
        sys.executable, str(SCRIPT), "--suite", "terms", "--model", "fake",
        "--benchmark", str(benchmark), "--predictions", str(predictions), *extra,
    ]  # fmt: skip


def run_with_closed_stdout(args: list[str]) -> subprocess.CompletedProcess[str]:
    """标准输出接到一个读端已经关闭的管道：任何写入（含退出时的缓冲刷新）都会失败。"""
    read_fd, write_fd = os.pipe()
    os.close(read_fd)
    try:
        return subprocess.run(
            args, stdout=write_fd, stderr=subprocess.PIPE, text=True, encoding="utf-8",
            cwd=REPO_ROOT, check=False,
        )  # fmt: skip
    finally:
        os.close(write_fd)


class ClosedStdoutTest(unittest.TestCase):
    def test_closed_stdout_exit_code_is_2(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "out"
            cases = [
                # (说明, 额外参数, 写好的文件, stderr 是否应提示"已写入")
                ("报告打印到标准输出", [], None, False),
                ("报告写文件后打印摘要", ["--report", str(target)], target, True),
                ("写基线后打印摘要", ["--write-baseline", str(target)], target, True),
            ]
            for name, extra, written, says_written in cases:
                with self.subTest(name):
                    target.unlink(missing_ok=True)
                    proc = run_with_closed_stdout(eval_args(TWENTY, PRED_17, *extra))
                    self.assertEqual(proc.returncode, 2, proc.stderr)
                    self.assertNotIn("Traceback", proc.stderr)
                    self.assertNotIn("Exception ignored", proc.stderr)
                    self.assertIn("标准输出", proc.stderr)
                    self.assertEqual("已写入" in proc.stderr, says_written, proc.stderr)
                    if written is not None:
                        self.assertTrue(written.is_file(), "摘要失败前文件应已写好")


class PathAliasTest(unittest.TestCase):
    """输出路径经符号链接加 `..` 或硬链接指向输入时拒绝；只是字面上像输入的合法路径照常写。"""

    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.bench = self.tmp / "bench.jsonl"
        shutil.copyfile(TWENTY, self.bench)
        self.before = self.bench.read_bytes()

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def symlink_dir(self, link: Path, target: Path) -> None:
        target.mkdir(parents=True, exist_ok=True)
        try:
            os.symlink(target, link, target_is_directory=True)
        except (OSError, NotImplementedError) as exc:
            # Windows 未开开发者模式时普通用户不能建符号链接。
            self.skipTest(f"本平台不能创建符号链接：{exc}")

    def write_baseline(self, out: Path, bench: Path | None = None) -> subprocess.CompletedProcess:
        args = eval_args(bench or self.bench, PRED_17, "--write-baseline", str(out))
        return subprocess.run(
            args, capture_output=True, text=True, encoding="utf-8", cwd=REPO_ROOT, check=False
        )

    def assert_refused(self, proc: subprocess.CompletedProcess, bench: Path) -> None:
        self.assertEqual(proc.returncode, 2, proc.stderr)
        self.assertIn("不能覆盖 --benchmark", proc.stderr)
        self.assertEqual(bench.read_bytes(), self.before, "输入文件被改动了")

    def test_hard_link_to_input_is_refused(self) -> None:
        alias = self.tmp / "alias.json"
        try:
            os.link(self.bench, alias)
        except (OSError, NotImplementedError) as exc:
            self.skipTest(f"本文件系统不支持硬链接：{exc}")
        self.assert_refused(self.write_baseline(alias), self.bench)

    def test_symlink_dotdot_resolving_to_input_is_refused(self) -> None:
        # link → deep/dir；deep/bench.jsonl 是输入。POSIX 上 link/../bench.jsonl 就是它。
        deep_bench = self.tmp / "deep" / "bench.jsonl"
        self.symlink_dir(self.tmp / "link", self.tmp / "deep" / "dir")
        shutil.copyfile(TWENTY, deep_bench)
        out = self.tmp / "link" / ".." / "bench.jsonl"
        # Windows 先按字面消去 `..`，out 指 tmp/bench.jsonl；POSIX 按链接解析，指 deep/bench.jsonl。
        target = self.bench if os.name == "nt" else deep_bench
        self.assert_refused(self.write_baseline(out, bench=target), target)

    def test_symlink_dotdot_that_only_looks_like_input_is_allowed(self) -> None:
        if os.name == "nt":
            self.skipTest("Windows 按字面消去 `..`，link/../bench.jsonl 确实就是输入")
        self.symlink_dir(self.tmp / "link", self.tmp / "deep" / "dir")
        out = self.tmp / "link" / ".." / "bench.jsonl"  # 实际是 deep/bench.jsonl，不是输入
        proc = self.write_baseline(out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(self.bench.read_bytes(), self.before)
        data = json.loads((self.tmp / "deep" / "bench.jsonl").read_text(encoding="utf-8"))
        self.assertEqual(data["suite"], "terms")

    def test_trailing_dot_is_another_file_on_posix(self) -> None:
        if os.name == "nt":
            self.skipTest("Windows 去掉末尾的点，见 test_outputs 的拒绝用例")
        proc = self.write_baseline(Path(f"{self.bench}."))
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(self.bench.read_bytes(), self.before)


class CleanupFailureTest(unittest.TestCase):
    """写入或替换失败、临时文件又删不掉时：报原来的错误，并给出残留路径。"""

    def test_original_error_kept(self) -> None:
        write_error = OSError(5, "输入输出错误")

        def failing_write(fd: int, *_: object, **__: object) -> None:
            os.close(fd)  # 模拟写到一半出错、文件已关闭
            raise write_error

        cases = [
            # (说明, 要打桩的函数, 打桩行为, 原错误)
            ("替换失败", "os.replace", OSError(28, "磁盘已满"), None),
            ("写入失败", "os.fdopen", failing_write, write_error),
        ]
        for name, target, effect, raised in cases:
            original = raised or effect
            with self.subTest(name), tempfile.TemporaryDirectory() as tmp:
                out = Path(tmp) / "out.json"
                out.write_bytes(b"old")
                with (
                    mock.patch(target, side_effect=effect),
                    mock.patch("os.unlink", side_effect=PermissionError(13, "拒绝访问")),
                    self.assertRaises(EvalError) as ctx,
                ):
                    atomic_write(out, b"new")
                msg = str(ctx.exception)
                self.assertIn(original.strerror, msg)
                self.assertIs(ctx.exception.__cause__, original)
                leftovers = [p for p in Path(tmp).iterdir() if p.name != "out.json"]
                self.assertEqual(len(leftovers), 1)
                self.assertIn(str(leftovers[0]), msg)
                self.assertIn("拒绝访问", msg)
                self.assertEqual(out.read_bytes(), b"old")

    def test_cleanup_ok_reports_only_original(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "out.json"
            with (
                mock.patch("os.replace", side_effect=OSError(28, "磁盘已满")),
                self.assertRaises(EvalError) as ctx,
            ):
                atomic_write(out, b"new")
            self.assertIn("磁盘已满", str(ctx.exception))
            self.assertNotIn("临时文件", str(ctx.exception))
            self.assertEqual(list(Path(tmp).iterdir()), [], "临时文件应已删除")


class InterruptBeforeReplaceTest(unittest.TestCase):
    """替换前收到 KeyboardInterrupt：旧输出不动，原中断照常抛出（T-09a Codex 第 1 轮）。"""

    def test_interrupt(self) -> None:
        cases = [
            # (说明, os.unlink 的打桩行为, 期望残留的临时文件数)
            ("清理成功", None, 0),
            ("清理失败", PermissionError(13, "拒绝访问"), 1),
        ]
        for name, unlink_effect, want_leftovers in cases:
            with self.subTest(name), tempfile.TemporaryDirectory() as tmp:
                out = Path(tmp) / "out.json"
                out.write_bytes(b"old")
                interrupt = KeyboardInterrupt()
                patches = [mock.patch("os.replace", side_effect=interrupt)]
                if unlink_effect is not None:
                    patches.append(mock.patch("os.unlink", side_effect=unlink_effect))
                with contextlib.ExitStack() as stack:
                    for p in patches:
                        stack.enter_context(p)
                    with self.assertRaises(KeyboardInterrupt) as ctx:
                        atomic_write(out, b"new")
                self.assertIs(ctx.exception, interrupt)
                self.assertEqual(out.read_bytes(), b"old")
                leftovers = [p for p in Path(tmp).iterdir() if p.name != "out.json"]
                self.assertEqual(len(leftovers), want_leftovers)
                notes = "\n".join(getattr(ctx.exception, "__notes__", []))
                if want_leftovers:
                    self.assertIn(str(leftovers[0]), notes)
                    self.assertIn("拒绝访问", notes)
                else:
                    self.assertEqual(notes, "")


class TempDirTest(unittest.TestCase):
    """临时文件建在解析后的实际目标目录（防御性：不依赖 mkstemp 是否做 abspath）。"""

    def test_mkstemp_gets_resolved_parent(self) -> None:
        real_mkstemp = tempfile.mkstemp
        seen: list[str] = []

        def spy(*args: object, **kwargs: object) -> tuple[int, str]:
            seen.append(str(kwargs["dir"]))
            return real_mkstemp(*args, **kwargs)  # type: ignore[arg-type]

        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "sub").mkdir()
            out = Path(tmp) / "sub" / ".." / "out.json"
            with mock.patch("tempfile.mkstemp", side_effect=spy):
                atomic_write(out, b"new")
            resolve = os.path.abspath if os.name == "nt" else os.path.realpath
            self.assertEqual(seen, [resolve(tmp)])
            self.assertEqual((Path(tmp) / "out.json").read_bytes(), b"new")


def _load_run_eval() -> object:
    spec = importlib.util.spec_from_file_location("run_eval_script", SCRIPT)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class DiscardStdoutTest(unittest.TestCase):
    """_discard_stdout 在 fileno 或 dup2 失败时也关掉空设备描述符。"""

    def test_devnull_closed_on_failure(self) -> None:
        run_eval_module = _load_run_eval()
        bad_stdout = mock.Mock()
        bad_stdout.fileno.side_effect = ValueError("I/O operation on closed file")
        cases = [
            ("fileno 失败", mock.patch.object(sys, "stdout", bad_stdout)),
            ("dup2 失败", mock.patch("os.dup2", side_effect=OSError(9, "Bad file descriptor"))),
        ]
        for name, failure in cases:
            with self.subTest(name):
                opened: list[int] = []
                real_open = os.open

                def spy_open(*args: object, **kwargs: object) -> int:
                    fd = real_open(*args, **kwargs)  # type: ignore[arg-type]
                    opened.append(fd)
                    return fd

                with mock.patch("os.open", side_effect=spy_open), failure:
                    run_eval_module._discard_stdout()  # type: ignore[attr-defined]
                self.assertEqual(len(opened), 1)
                with self.assertRaises(OSError, msg="空设备描述符应已关闭"):
                    os.fstat(opened[0])


class TenThousandTest(unittest.TestCase):
    """1 万条合成基准走完整 CLI：门槛两侧和满分。"""

    TOTAL = 10_000
    MAX_SECONDS = 30  # 本机约 1 秒；给 CI 慢机器留余量，防止出现平方级退化

    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory()
        cls.tmp = Path(cls._tmp.name)
        cls.bench = cls.tmp / "terms.10k.jsonl"
        lines = [
            json.dumps(
                {"id": f"k-{i:05d}", "term": f"term{i}", "context": f"Context {i}.",
                 "course": "合成课程", "accepted": [f"译{i}"]},
                ensure_ascii=False,
            )
            for i in range(cls.TOTAL)
        ]  # fmt: skip
        cls.bench.write_text("\n".join(lines) + "\n", encoding="utf-8")

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    def predictions(self, correct: int) -> Path:
        path = self.tmp / f"pred-{correct}.jsonl"
        rows = (
            {"id": f"k-{i:05d}", "output": f"译{i}" if i < correct else "错"}
            for i in range(self.TOTAL)
        )
        path.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
        return path

    def test_boundaries(self) -> None:
        cases = [
            # (说明, 答对数, 期望退出码, 报告里的正确率)
            ("84.99%", 8499, 1, "84.99%"),
            ("85.00%", 8500, 0, "85.00%"),
            ("100%", 10_000, 0, "100.00%"),
        ]
        for name, correct, want_code, want_pct in cases:
            with self.subTest(name):
                start = time.monotonic()
                try:
                    proc, report = run_eval(
                        benchmark=self.bench,
                        predictions=self.predictions(correct),
                        timeout=self.MAX_SECONDS,
                    )
                except subprocess.TimeoutExpired:
                    self.fail(f"{name}：超过 {self.MAX_SECONDS} 秒仍未结束")
                elapsed = time.monotonic() - start
                self.assertEqual(proc.returncode, want_code, proc.stderr)
                self.assertLess(elapsed, self.MAX_SECONDS)
                self.assertIn(f"| 术语译法正确率 | {want_pct} |", report)
                self.assertIn(f"| 答对 / 总数 | {correct} / {self.TOTAL} |", report)
                wrong = self.TOTAL - correct
                self.assertIn(f"## 答错的条目（{wrong}）", report)
                rows = [ln for ln in report.splitlines() if ln.startswith("| k-")]
                self.assertEqual(len(rows), wrong)


if __name__ == "__main__":
    unittest.main()
