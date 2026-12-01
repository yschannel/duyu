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
from unittest import mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_PATH = ROOT / "scripts" / "hooks" / "stop_check_docs.py"
_SPEC = importlib.util.spec_from_file_location("stop_check_docs", _PATH)
assert _SPEC and _SPEC.loader
hook = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(hook)


def _result(code: int, out: str, err: str = "") -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(args=[], returncode=code, stdout=out, stderr=err)


BLOCK, REPORT, SILENT = "block", "report", "silent"
CHECK, MAIN = "check-docs", "main"
OLD = {"ERROR docs/old.md 没有登记"}


class StopCheckDocsTest(unittest.TestCase):
    """拦截用 stdout 上的 {"decision": "block"} 表达，只提醒用 {"systemMessage": …}；脚本自己的退出码永远是 0。

    是否拦截只看"和 origin/main 相比有没有新出现的 ERROR 行"；baseline 是在 main 上跑出的 ERROR 行集合，None 表示跑不出来。
    """

    def _run(self, payload: str, check_result: subprocess.CompletedProcess | None, baseline: set[str] | None):
        calls: list[str] = []

        def fake_check() -> subprocess.CompletedProcess:
            calls.append(CHECK)
            assert check_result is not None, "这个用例不应运行 check-docs"
            return check_result

        def fake_baseline() -> set[str] | None:
            calls.append(MAIN)
            return baseline

        out = io.StringIO()
        code = hook.run(io.StringIO(payload), out, fake_check, fake_baseline)
        return code, out.getvalue(), calls

    def test_table(self) -> None:
        active = json.dumps({"stop_hook_active": True})
        status_31 = "ERROR status 记录共 31 条，超过 30 条\n"
        cases = [
            # (说明, stdin, check-docs 结果, main 上的 ERROR 行, 期望, 输出应含, 依次运行了什么)
            ("通过就放行，不跑 main", "{}", _result(0, "OK\n"), OLD, SILENT, "", [CHECK]),
            ("已经被拦过一次就放行，什么都不跑", active, None, OLD, SILENT, "", []),
            ("stdin 不是 JSON 也照常检查", "not json", _result(1, "ERROR y\n"), set(), BLOCK, "ERROR y", [CHECK, MAIN]),
            ("stdin 为空也照常检查", "", _result(0, "OK\n"), OLD, SILENT, "", [CHECK]),
            ("新错误：拦下", "{}", _result(1, "ERROR docs/new.md 没有登记\n"), OLD, BLOCK, "docs/new.md", [CHECK, MAIN]),
            ("全是 main 上已有的：只提醒", "{}", _result(1, "ERROR docs/old.md 没有登记\n"), OLD, REPORT, "docs/old.md", [CHECK, MAIN]),
            ("新旧都有：拦下，理由里两条都在", "{}",
             _result(1, "ERROR docs/old.md 没有登记\nERROR docs/new.md 没有登记\n"), OLD, BLOCK, "docs/old.md", [CHECK, MAIN]),
            ("不带路径的错误，main 没有（status 超限）：拦下", "{}", _result(1, status_31), OLD, BLOCK, "31 条", [CHECK, MAIN]),
            ("同一检查项数字变了也算新错误", "{}",
             _result(1, "ERROR status 记录共 32 条，超过 30 条\n"), {status_31.strip()}, BLOCK, "32 条", [CHECK, MAIN]),
            ("main 跑不出来：照旧拦下", "{}", _result(1, "ERROR docs/old.md 没有登记\n"), None, BLOCK, "docs/old.md", [CHECK, MAIN]),
            ("认不出 ERROR 行：直接拦下，不跑 main", "{}", _result(1, "Traceback …\n"), OLD, BLOCK, "Traceback", [CHECK]),
            ("检查器崩溃（stderr 有内容）：已有的 ERROR 不能掩盖它，直接拦下", "{}",
             _result(1, "ERROR docs/old.md 没有登记\n", "Traceback (most recent call last): boom\n"), OLD, BLOCK, "boom", [CHECK]),
        ]
        for name, payload, result, baseline, want, want_text, want_calls in cases:
            with self.subTest(name):
                code, out, calls = self._run(payload, result, baseline)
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


# 临时仓库里的假 check-docs：errors.txt 每行一条错误；所在目录有 .anon-words 时多报一条
FAKE_CHECK_DOCS = "\n".join([
    "import sys",
    "from pathlib import Path",
    "root = Path(__file__).resolve().parent.parent",
    "lines = [l for l in (root / 'errors.txt').read_text(encoding='utf-8').splitlines() if l]",
    "extra = root / '.anon-words'",
    "if extra.exists():",
    "    lines.append('anon ' + extra.read_text(encoding='utf-8').strip())",
    "expect = root / 'expect.txt'  # 列在这里的文件必须出现在 git ls-files 里（模拟真实 check-docs 靠它列文件）",
    "if expect.exists():",
    "    import subprocess",
    "    listed = subprocess.run(['git', 'ls-files', '--cached', '--others', '--exclude-standard'], cwd=root,",
    "                            capture_output=True, text=True).stdout.split()",
    "    lines += ['missing ' + n for n in expect.read_text(encoding='utf-8').split() if n not in listed]",
    "for line in lines:",
    "    print('ERROR ' + line)",
    "sys.exit(1 if lines else 0)",
    "",
])


class MainErrorsTest(unittest.TestCase):
    """在临时 git 仓库里验证：按 origin/main 的 blob 原样写出快照，跑那边自己的 check-docs。

    对源仓库只读；快照里的 git 与环境隔离；只删本次新建的目录。
    """

    def _git(self, *args: str, cwd: Path | None = None) -> str:
        return subprocess.run(["git", *args], cwd=cwd or self.repo, check=True, capture_output=True, text=True).stdout

    def setUp(self) -> None:
        if not shutil.which("git"):
            self.skipTest("没有 git")
        self.repo = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.repo, True)
        self.tmp = Path(tempfile.mkdtemp())  # 快照落到这里，方便断言有没有残留
        self.addCleanup(shutil.rmtree, self.tmp, True)
        patcher = mock.patch.object(tempfile, "tempdir", str(self.tmp))
        patcher.start()
        self.addCleanup(patcher.stop)
        self._git("init", "-q")
        self._git("config", "user.email", "t@example.invalid")
        self._git("config", "user.name", "t")
        (self.repo / "scripts").mkdir()
        (self.repo / "scripts" / "check-docs.py").write_text(FAKE_CHECK_DOCS, encoding="utf-8")
        (self.repo / "errors.txt").write_text("old\n", encoding="utf-8")
        self._commit_main("base")

    def _commit_main(self, message: str) -> None:
        self._git("add", "-A")
        self._git("commit", "-q", "-m", message)
        self._git("update-ref", "refs/remotes/origin/main", "HEAD")

    def _leftovers(self) -> list[str]:
        return sorted(p.name for p in self.tmp.iterdir())

    def _registered(self) -> int:
        return len([l for l in self._git("worktree", "list", "--porcelain").splitlines() if l.startswith("worktree ")])

    def _git_dir_files(self) -> dict[str, bytes]:
        git_dir = self.repo / ".git"
        return {str(p.relative_to(git_dir)): p.read_bytes() for p in git_dir.rglob("*") if p.is_file()}

    def test_reads_errors_from_main_not_from_working_tree(self) -> None:
        (self.repo / "errors.txt").write_text("old\nnew\n", encoding="utf-8")
        self._git("commit", "-q", "-am", "branch adds an error")
        (self.repo / "errors.txt").write_text("old\nnew\nuncommitted\n", encoding="utf-8")
        self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})

    def test_local_anon_words_is_never_copied_to_main(self) -> None:
        # 词表不进仓库，也不复制到快照：main 那边看不到它，匿名错误一律算新错误（宁可多拦）
        (self.repo / ".anon-words").write_text("secret-word", encoding="utf-8")
        self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})

    def test_leaves_nothing_behind_and_source_repo_untouched(self) -> None:
        before = self._git_dir_files()
        self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})
        self.assertEqual(self._leftovers(), [], "git 生成的只读文件也要删干净")
        self.assertEqual(self._registered(), 1, "不应该留下 worktree 登记")
        self.assertEqual(self._git_dir_files(), before, "源仓库的 .git 一个字节都不能变")

    def test_inherited_git_env_cannot_touch_source_repo(self) -> None:
        # 在 git 钩子等场景下，hook 可能继承指向源仓库的 GIT_DIR / GIT_WORK_TREE / GIT_INDEX_FILE
        (self.repo / ".gitignore").write_text(".anon-words\n", encoding="utf-8")
        self._commit_main("ignore anon words")
        (self.repo / ".anon-words").write_text("secret-word", encoding="utf-8")
        git_dir = self.repo / ".git"
        before = self._git_dir_files()
        env = {"GIT_DIR": str(git_dir), "GIT_WORK_TREE": str(self.repo), "GIT_INDEX_FILE": str(git_dir / "index")}
        with mock.patch.object(hook, "inherited_env", return_value={**os.environ, **env}):
            self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})
        self.assertEqual(self._git_dir_files(), before, "源仓库的索引和对象都不能被快照改动")

    def test_repo_and_global_git_hooks_never_run(self) -> None:
        marker = self.tmp.parent / f"hook-ran-{self.tmp.name}"
        self.addCleanup(lambda: marker.unlink(missing_ok=True))
        body = f"#!/bin/sh\ntouch '{marker.as_posix()}'\nexit 1\n"
        global_hooks = self.repo.parent / f"global-hooks-{self.repo.name}"
        global_hooks.mkdir()
        self.addCleanup(shutil.rmtree, global_hooks, True)
        for folder in (self.repo / ".git" / "hooks", global_hooks):
            for name in ("post-checkout", "post-index-change", "reference-transaction"):
                (folder / name).write_text(body, encoding="utf-8", newline="\n")
                (folder / name).chmod(0o755)
        global_config = global_hooks / "gitconfig"
        global_config.write_text(f"[core]\n\thooksPath = {global_hooks.as_posix()}\n", encoding="utf-8")
        with mock.patch.object(hook, "inherited_env", return_value={**os.environ, "GIT_CONFIG_GLOBAL": str(global_config)}):
            self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})
        self.assertFalse(marker.exists(), "跑 main 时不应执行任何 git 钩子")

    def test_timeout_returns_none_and_cleans_up(self) -> None:
        slow = FAKE_CHECK_DOCS.replace("import sys", "import sys, time\ntime.sleep(30)")
        (self.repo / "scripts" / "check-docs.py").write_text(slow, encoding="utf-8")
        self._commit_main("slow")
        self.assertIsNone(hook.main_errors(self.repo, timeout=2))
        self.assertEqual(self._leftovers(), [])

    def test_unknown_without_origin_main(self) -> None:
        self._git("update-ref", "-d", "refs/remotes/origin/main")
        self.assertIsNone(hook.main_errors(self.repo))
        self.assertEqual(self._leftovers(), [])

    def test_export_attributes_do_not_change_snapshot(self) -> None:
        # 快照按 blob 原样写出：export-ignore 不丢文件，export-subst 不改内容
        (self.repo / "errors.txt").write_text("old\n$Format:x$\n", encoding="utf-8")
        (self.repo / "doc.md").write_text("x\n", encoding="utf-8")
        (self.repo / "expect.txt").write_text("doc.md\n", encoding="utf-8")
        (self.repo / ".gitattributes").write_text("errors.txt export-subst\ndoc.md export-ignore\n", encoding="utf-8")
        self._commit_main("export attributes")
        self.assertEqual(hook.main_errors(self.repo), {"ERROR old", "ERROR $Format:x$"})

    def test_tracked_but_ignored_files_are_seen_by_main_check(self) -> None:
        (self.repo / ".gitignore").write_text("*.log\n", encoding="utf-8")
        (self.repo / "keep.log").write_text("x\n", encoding="utf-8")
        (self.repo / "expect.txt").write_text("keep.log\n", encoding="utf-8")
        self._git("add", "-f", "keep.log")
        self._commit_main("tracked ignored file")
        self.assertEqual(hook.main_errors(self.repo), {"ERROR old"})

    def test_submodule_makes_baseline_unknown(self) -> None:
        head = self._git("rev-parse", "HEAD").strip()
        self._git("update-index", "--add", "--cacheinfo", f"160000,{head},sub")
        self._git("commit", "-q", "-m", "gitlink")
        self._git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.assertIsNone(hook.main_errors(self.repo))
        self.assertEqual(self._leftovers(), [])

    def _partial_clone(self) -> Path:
        self._git("config", "uploadpack.allowFilter", "true")
        clone = self.repo.parent / f"partial-{self.repo.name}"
        self.addCleanup(shutil.rmtree, clone, True)
        self._git(
            "clone", "-q", "--origin", "origin", "--no-checkout", "--filter=blob:none", self.repo.as_uri(), str(clone),
        )
        self._git("update-ref", "refs/remotes/origin/main", "refs/remotes/origin/HEAD", cwd=clone)
        return clone

    def _assert_no_fetch(self, clone: Path) -> None:
        git_dir = clone / ".git"
        before = {str(p.relative_to(git_dir)) for p in git_dir.rglob("*") if p.is_file()}
        self.assertIsNone(hook.main_errors(clone))
        after = {str(p.relative_to(git_dir)) for p in git_dir.rglob("*") if p.is_file()}
        self.assertEqual(after - before, set(), "源仓库不能多出按需下载的对象")
        self.assertEqual(self._leftovers(), [])

    def test_partial_clone_never_fetches_into_source_repo(self) -> None:
        # 部分克隆里本地缺 blob：读基线不能按需下载、往源仓库写 pack，缺对象就返回未知、照旧拦截
        self._assert_no_fetch(self._partial_clone())

    def test_partial_clone_never_fetches_even_if_git_ignores_no_lazy_fetch(self) -> None:
        # Git 2.44 之前不认识 GIT_NO_LAZY_FETCH，会悄悄忽略它；去掉这个变量模拟旧版，仍然不能下载
        clone = self._partial_clone()
        real_env = hook.source_env

        def old_git_env() -> dict[str, str]:
            env = real_env()
            env.pop("GIT_NO_LAZY_FETCH", None)
            return env

        with mock.patch.object(hook, "source_env", old_git_env):
            self._assert_no_fetch(clone)

    def test_truncated_cat_file_output_makes_baseline_unknown(self) -> None:
        real_git = hook._git

        def truncated(cwd: Path, *args: str, **kwargs: object) -> bytes:
            out = real_git(cwd, *args, **kwargs)
            return out[:-3] if args[:1] == ("cat-file",) else out

        with mock.patch.object(hook, "_git", truncated):
            self.assertIsNone(hook.main_errors(self.repo))
        self.assertEqual(self._leftovers(), [])

    def test_linked_worktree_works(self) -> None:
        linked = self.repo.parent / f"linked-{self.repo.name}"
        self.addCleanup(shutil.rmtree, linked, True)
        self._git("worktree", "add", "--detach", "-q", str(linked), "HEAD")
        self.assertEqual(hook.main_errors(linked), {"ERROR old"})
        self.assertEqual(self._leftovers(), [])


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
