"""scripts/hooks/stop_check_docs.py 与 .claude/settings.json 里 Stop hook 命令的行为测试（只用标准库）。

运行：python -m unittest discover -s scripts/tests -v
"""

import importlib.util
import io
import json
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_PATH = ROOT / "scripts" / "hooks" / "stop_check_docs.py"
_SPEC = importlib.util.spec_from_file_location("stop_check_docs", _PATH)
assert _SPEC and _SPEC.loader
hook = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(hook)


def _result(code: int, out: str) -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(args=[], returncode=code, stdout=out, stderr="")


BLOCK, REPORT, SILENT = "block", "report", "silent"


class StopCheckDocsTest(unittest.TestCase):
    """拦截用 stdout 上的 {"decision": "block"} 表达，只提醒用 {"systemMessage": …}；脚本自己的退出码永远是 0。"""

    def _run(self, payload: str, check_result: subprocess.CompletedProcess | None, changed: set[str] | None):
        calls: list[int] = []

        def fake_check() -> subprocess.CompletedProcess:
            calls.append(1)
            assert check_result is not None, "这个用例不应运行 check-docs"
            return check_result

        out = io.StringIO()
        code = hook.run(io.StringIO(payload), out, fake_check, lambda: changed)
        return code, out.getvalue(), len(calls)

    def test_table(self) -> None:
        mine = {"docs/new.md", "scripts/x.py"}
        cases = [
            # (说明, stdin, check-docs 结果, 本分支改过的文件, 期望, 输出应含, 是否运行 check-docs)
            ("通过就放行", "{}", _result(0, "OK\n"), mine, SILENT, "", 1),
            ("错误涉及本分支改过的文件就拦下", "{}", _result(1, "ERROR docs/new.md 没有登记\n"), mine, BLOCK, "ERROR docs/new.md 没有登记", 1),
            ("已经被拦过一次就放行，避免死循环", json.dumps({"stop_hook_active": True}), None, mine, SILENT, "", 0),
            ("stdin 不是 JSON 也照常检查", "not json", _result(1, "ERROR scripts/x.py y\n"), mine, BLOCK, "ERROR scripts/x.py y", 1),
            ("stdin 为空也照常检查", "", _result(0, "OK\n"), mine, SILENT, "", 1),
            ("错误全是 main 上已有的：只提醒不拦截", "{}", _result(1, "ERROR docs/old.md 没有登记\n"), mine, REPORT, "docs/old.md", 1),
            ("本分支没改任何文件：只提醒不拦截", "{}", _result(1, "ERROR docs/old.md 没有登记\n"), set(), REPORT, "docs/old.md", 1),
            ("新旧错误都有：拦下，理由里两条都在", "{}",
             _result(1, "ERROR docs/old.md 没有登记\nERROR docs/new.md 没有登记\n"), mine, BLOCK, "docs/old.md", 1),
            ("判断不出改过哪些文件：照旧拦下", "{}", _result(1, "ERROR docs/old.md 没有登记\n"), None, BLOCK, "docs/old.md", 1),
            ("输出里认不出 ERROR 行：照旧拦下", "{}", _result(1, "Traceback …\n"), mine, BLOCK, "Traceback", 1),
        ]
        for name, payload, result, changed, want, want_text, want_calls in cases:
            with self.subTest(name):
                code, out, calls = self._run(payload, result, changed)
                self.assertEqual(code, 0)
                self.assertEqual(calls, want_calls)
                if want == SILENT:
                    self.assertEqual(out, "")
                    continue
                message = json.loads(out)
                if want == BLOCK:
                    self.assertEqual(message["decision"], "block")
                    self.assertIn(want_text, message["reason"])
                    self.assertIn("check-docs", message["reason"])
                else:
                    self.assertNotIn("decision", message)
                    self.assertIn(want_text, message["systemMessage"])


class ChangedPathsTest(unittest.TestCase):
    """在临时 git 仓库里验证"本分支改过的文件"：相对 origin/main 的分叉点，含已提交、未提交、新增未跟踪、已删除。"""

    def _git(self, *args: str) -> str:
        return subprocess.run(["git", *args], cwd=self.repo, check=True, capture_output=True, text=True).stdout

    def setUp(self) -> None:
        if not shutil.which("git"):
            self.skipTest("没有 git")
        self.repo = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.repo, True)
        self._git("init", "-q")
        self._git("config", "user.email", "t@example.invalid")
        self._git("config", "user.name", "t")
        for name in ("base.md", "gone.md", "edit.md"):
            (self.repo / name).write_text(name, encoding="utf-8")
        self._git("add", ".")
        self._git("commit", "-q", "-m", "base")
        self._git("update-ref", "refs/remotes/origin/main", "HEAD")

    def test_collects_every_kind_of_change(self) -> None:
        (self.repo / "committed.md").write_text("c", encoding="utf-8")
        self._git("add", "committed.md")
        self._git("commit", "-q", "-m", "on branch")
        (self.repo / "edit.md").write_text("changed", encoding="utf-8")
        (self.repo / "gone.md").unlink()
        (self.repo / "untracked.md").write_text("u", encoding="utf-8")
        self.assertEqual(hook.changed_paths(self.repo), {"committed.md", "edit.md", "gone.md", "untracked.md"})

    def test_unknown_without_origin_main(self) -> None:
        self._git("update-ref", "-d", "refs/remotes/origin/main")
        self.assertIsNone(hook.changed_paths(self.repo))


def _stop_command() -> str:
    settings = json.loads((ROOT / ".claude" / "settings.json").read_text(encoding="utf-8"))
    return settings["hooks"]["Stop"][0]["hooks"][0]["command"]


class StopCommandLauncherTest(unittest.TestCase):
    """启动器（uv）自身失败时，Claude Code 只能看到命令的退出码：不能是 2，否则每次 Stop 都被拦、会话结束不了。"""

    def setUp(self) -> None:
        self.bash = shutil.which("bash")
        if not self.bash:
            self.skipTest("没有 bash，无法按 Claude Code 的方式运行 hook 命令")
        if os.name == "nt" and ("system32" in self.bash.lower() or "windowsapps" in self.bash.lower()):
            self.skipTest(f"找到的是 WSL 的 bash（{self.bash}），不是 Claude Code 用的 Git Bash")

    def _empty_dir(self) -> str:
        """每个用例一个新目录，避免前一个用例放进去的假 uv 留到下一个用例。"""
        path = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, path, True)
        return path

    def _run_command(self, path: str, payload: str) -> subprocess.CompletedProcess:
        # 固定诊断语言：非英文系统上 bash 的"command not found"可能被本地化，断言会对不上
        env = {**os.environ, "PATH": path, "CLAUDE_PROJECT_DIR": str(ROOT), "LANG": "C", "LC_ALL": "C", "LANGUAGE": "C"}
        return subprocess.run(
            [self.bash, "-c", _stop_command()], input=payload, env=env,
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60,
        )

    def _fake_uv(self, exit_code: int) -> str:
        directory = self._empty_dir()
        fake = Path(directory) / "uv"
        fake.write_text(f"#!/bin/sh\necho 'fake uv exit {exit_code}' >&2\nexit {exit_code}\n", encoding="utf-8", newline="\n")
        fake.chmod(0o755)
        return directory + os.pathsep + os.environ.get("PATH", "")

    def test_launcher_failures_do_not_block(self) -> None:
        cases = [
            # (说明, 生成 PATH, stderr 应含：证明失败确实来自这个场景)
            ("uv 自己以 2 退出（如找不到 Python 3.12）", lambda: self._fake_uv(2), "fake uv exit 2"),
            ("uv 自己以 1 退出", lambda: self._fake_uv(1), "fake uv exit 1"),
            ("没装 uv", self._empty_dir, "uv: command not found"),
        ]
        for name, make_path, want_stderr in cases:
            for payload in ("{}", json.dumps({"stop_hook_active": True})):
                with self.subTest(name, payload=payload):
                    result = self._run_command(make_path(), payload)
                    self.assertEqual(result.returncode, 1, "启动失败应当作为非阻塞错误报告；退出码 2 会让 Claude Code 每次都拦截")
                    self.assertIn(want_stderr, result.stderr)
                    self.assertNotIn('"block"', result.stdout)


if __name__ == "__main__":
    unittest.main()
