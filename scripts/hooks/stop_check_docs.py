#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：什么都不输出。
- 不通过：再把 origin/main 的快照跑一遍那边自己的 check-docs，比较两边的 ERROR 行。
  - 有 main 上没有的错误（本分支引入的）：在 stdout 输出 {"decision": "block", "reason": …}，
    Claude Code 会把理由交给 Claude，让它先修好再结束。
  - 全是 main 上已有的：只输出 {"systemMessage": …} 提醒，不拦截，免得每轮都被别人的问题拦一次。
  - main 那边跑不出来（没有 origin/main、超时等）、输出里认不出 ERROR 行、或检查器往 stderr 写了东西
    （崩溃，已有的 ERROR 不能掩盖它）：照旧拦截，宁可多拦。
- main 的快照：git archive origin/main 解到本 worktree 的 git 目录下的私有目录（不用 git worktree，
  不登记、不检出、不执行 git 钩子）；所有步骤共用 60 秒预算，保证 finally 清理；每次开跑前只在
  私有目录里清掉上次被强制终止留下的旧快照；本机 .anon-words 不复制过去。
- stdin 里 stop_hook_active 为 true（这一轮已经被拦过一次）：直接放行，避免反复拦截。
脚本自己的退出码永远是 0：拦截只靠 JSON 表达。.claude/settings.json 里的命令再把启动器（uv）的
任何失败统一改成退出码 1，于是"退出码 2 = 拦截"这条路完全不用，启动失败只会作为非阻塞错误报告出来。
只用标准库。
"""

from __future__ import annotations

import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
from pathlib import Path
from typing import Callable, TextIO

ROOT = Path(__file__).resolve().parents[2]
AREA_NAME = "check-docs-main"  # 快照放在本 worktree 自己的 git 目录下的这个子目录里，清理只碰这里
MAIN_TIMEOUT = 60  # 秒；跑 main 的所有步骤共用；必须明显短于 .claude/settings.json 的 120 秒，保证 finally 来得及清理
STALE_SECONDS = 600  # 私有目录里超过 10 分钟的快照视为上次被强制终止后留下的；更新的可能是另一个会话正在用的
# 本机的匿名检查词表 .anon-words 不复制到快照：词表不能离开仓库目录。代价是匿名错误一律算新错误、照拦。


def run_check_docs(root: Path = ROOT, timeout: float | None = None) -> subprocess.CompletedProcess:
    # Windows 上子进程默认按 GBK 输出，这里统一成 UTF-8，和下面的解码一致
    env = {**os.environ, "PYTHONIOENCODING": "utf-8"}
    return subprocess.run(
        [sys.executable, str(root / "scripts" / "check-docs.py")],
        cwd=root, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env, timeout=timeout,
    )


def error_lines(output: str) -> set[str]:
    return {line.strip() for line in output.splitlines() if line.startswith("ERROR")}


def _git(root: Path, *args: str, timeout: float) -> bytes:
    return subprocess.run(["git", *args], cwd=root, capture_output=True, check=True, timeout=timeout).stdout


def snapshot_area(root: Path = ROOT, timeout: float = 30) -> Path:
    """本 worktree 自己的 git 目录下的私有目录（主 worktree 是 .git/，其他 worktree 是 .git/worktrees/<名>/）。"""
    git_dir = Path(_git(root, "rev-parse", "--git-dir", timeout=timeout).decode("utf-8").strip())
    return (root / git_dir if not git_dir.is_absolute() else git_dir) / AREA_NAME


def cleanup_snapshots(area: Path, older_than: float = STALE_SECONDS) -> None:
    """清掉私有目录里上次被强制终止（如 Claude Code 的 hook 超时）后留下的快照；私有目录以外一律不碰。"""
    now = time.time()
    for entry in area.iterdir() if area.is_dir() else ():
        try:
            stale = now - entry.lstat().st_mtime > older_than
        except OSError:
            continue
        if stale:
            shutil.rmtree(entry, ignore_errors=True)


def main_errors(root: Path = ROOT, timeout: float = MAIN_TIMEOUT) -> set[str] | None:
    """把 origin/main 的已跟踪文件解到私有目录，跑那边自己的 check-docs，返回 ERROR 行；跑不出来或超时返回 None。

    不用 git worktree：不登记、不检出，所以不执行仓库的 git 钩子，也不会误删别处的目录。
    """
    deadline = time.monotonic() + timeout

    def left() -> float:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise subprocess.TimeoutExpired("check-docs@origin/main", timeout)
        return remaining

    tree: Path | None = None
    try:
        area = snapshot_area(root, timeout=left())
        cleanup_snapshots(area)
        area.mkdir(exist_ok=True)
        tree = Path(tempfile.mkdtemp(dir=area))
        archive = _git(root, "archive", "--format=tar", "origin/main", timeout=left())
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            tar.extractall(tree, filter="data")
        # 快照自成一个仓库：check-docs 用 git ls-files 列文件，未跟踪的文件也会列出
        _git(tree, "init", "-q", timeout=left())
        return error_lines(run_check_docs(tree, timeout=left()).stdout)
    except (OSError, subprocess.SubprocessError, tarfile.TarError):
        return None
    finally:
        if tree is not None:
            shutil.rmtree(tree, ignore_errors=True)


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
