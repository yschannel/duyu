#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：什么都不输出。
- 不通过：再在 origin/main 的临时 worktree 里跑一遍那边自己的 check-docs，比较两边的 ERROR 行。
  - 有 main 上没有的错误（本分支引入的）：在 stdout 输出 {"decision": "block", "reason": …}，
    Claude Code 会把理由交给 Claude，让它先修好再结束。
  - 全是 main 上已有的：只输出 {"systemMessage": …} 提醒，不拦截，免得每轮都被别人的问题拦一次。
  - main 那边跑不出来（没有 origin/main、超时等）、输出里认不出 ERROR 行、或检查器往 stderr 写了东西
    （崩溃，已有的 ERROR 不能掩盖它）：照旧拦截，宁可多拦。
- 跑 main 用的临时 worktree：不执行仓库的 git 钩子；自有 60 秒超时，保证 finally 清理；
  每次开跑前清掉上次被强制终止留下的残留；本机 .anon-words 不复制过去。
- stdin 里 stop_hook_active 为 true（这一轮已经被拦过一次）：直接放行，避免反复拦截。
脚本自己的退出码永远是 0：拦截只靠 JSON 表达。.claude/settings.json 里的命令再把启动器（uv）的
任何失败统一改成退出码 1，于是"退出码 2 = 拦截"这条路完全不用，启动失败只会作为非阻塞错误报告出来。
只用标准库。
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Callable, TextIO

ROOT = Path(__file__).resolve().parents[2]
HOLDER_PREFIX = "check-docs-main-"  # 临时 worktree 外层目录的前缀，清理残留时只认这个前缀
MAIN_TIMEOUT = 60  # 秒；必须明显短于 .claude/settings.json 的 120 秒，保证超时后 finally 还来得及清理
STALE_SECONDS = 600  # 超过 10 分钟的同前缀目录视为上次被强制终止后留下的；更新的可能是另一个会话正在用的
# 本机的匿名检查词表 .anon-words 不复制到 main 那边：词表不能离开仓库目录。代价是匿名错误一律算新错误、照拦。


def run_check_docs(root: Path = ROOT, timeout: float | None = None) -> subprocess.CompletedProcess:
    # Windows 上子进程默认按 GBK 输出，这里统一成 UTF-8，和下面的解码一致
    env = {**os.environ, "PYTHONIOENCODING": "utf-8"}
    return subprocess.run(
        [sys.executable, str(root / "scripts" / "check-docs.py")],
        cwd=root, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env, timeout=timeout,
    )


def error_lines(output: str) -> set[str]:
    return {line.strip() for line in output.splitlines() if line.startswith("ERROR")}


def _git(root: Path, *args: str, check: bool = True, timeout: float = 30) -> str:
    result = subprocess.run(
        ["git", *args], cwd=root, capture_output=True, text=True, encoding="utf-8", check=check, timeout=timeout,
    )
    return result.stdout


def _remove(root: Path, tree: Path) -> None:
    _git(root, "worktree", "remove", "--force", str(tree), check=False)
    shutil.rmtree(tree.parent, ignore_errors=True)


def cleanup_stale(root: Path = ROOT, tmp_root: Path | None = None, older_than: float = STALE_SECONDS) -> None:
    """清掉上次被强制终止（如 Claude Code 的 hook 超时）后留下的临时 worktree 和目录。"""
    tmp_root = tmp_root or Path(tempfile.gettempdir())
    now = time.time()

    def stale(holder: Path) -> bool:
        return holder.name.startswith(HOLDER_PREFIX) and (
            not holder.exists() or now - holder.stat().st_mtime > older_than
        )

    try:
        listing = _git(root, "worktree", "list", "--porcelain")
    except (OSError, subprocess.SubprocessError):
        return
    for line in listing.splitlines():
        if line.startswith("worktree ") and stale(Path(line[len("worktree "):]).parent):
            _remove(root, Path(line[len("worktree "):]))
    for holder in tmp_root.glob(HOLDER_PREFIX + "*"):
        if holder.is_dir() and stale(holder):
            shutil.rmtree(holder, ignore_errors=True)
    _git(root, "worktree", "prune", check=False)


def main_errors(root: Path = ROOT, timeout: float = MAIN_TIMEOUT) -> set[str] | None:
    """在 origin/main 的临时 worktree 里跑那边自己的 check-docs，返回 ERROR 行；跑不出来或超时返回 None。"""
    cleanup_stale(root)
    holder = Path(tempfile.mkdtemp(prefix=HOLDER_PREFIX))
    tree = holder / "main"
    try:
        # 指向不存在的钩子目录：检出 main 时不执行仓库里的任何 git 钩子，钩子失败也就不会留下半截登记
        _git(root, "-c", f"core.hooksPath={holder / 'no-hooks'}", "worktree", "add", "--detach", "-q", str(tree), "origin/main")
        return error_lines(run_check_docs(tree, timeout=timeout).stdout)
    except (OSError, subprocess.SubprocessError):
        return None
    finally:
        _remove(root, tree)
        _git(root, "worktree", "prune", check=False)


def already_blocked(raw: str) -> bool:
    try:
        payload = json.loads(raw) if raw.strip() else {}
    except json.JSONDecodeError:
        return False
    return isinstance(payload, dict) and payload.get("stop_hook_active") is True


def decide(output: str, crashed: bool, baseline: Callable[[], set[str] | None]) -> dict[str, str]:
    errors = error_lines(output)
    known = baseline() if errors and not crashed else None
    new = errors - known if known is not None else errors
    if crashed or not errors or new:
        listed = "".join(f"{line}\n" for line in sorted(new)) if known is not None else ""
        head = f"其中 main 上没有、由本分支引入的：\n{listed}\n完整输出：\n" if listed else ""
        return {"decision": "block", "reason": "scripts/check-docs.py 没有通过，请先修好再结束。" + head + output}
    return {"systemMessage": "check-docs 没有通过，但错误都是 origin/main 上已有的，没有拦截：\n" + output}


def run(
    stdin: TextIO,
    stdout: TextIO,
    check: Callable[[], subprocess.CompletedProcess],
    baseline: Callable[[], set[str] | None] = main_errors,
) -> int:
    if already_blocked(stdin.read()):
        return 0
    result = check()
    if result.returncode == 0:
        return 0
    crashed = bool(result.stderr.strip())  # check-docs 只往 stdout 写 ERROR；stderr 有内容说明检查器本身出错了
    stdout.write(json.dumps(decide(result.stdout + result.stderr, crashed, baseline), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run(sys.stdin, sys.stdout, run_check_docs))
