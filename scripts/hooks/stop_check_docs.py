#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：什么都不输出。
- 不通过：再在 origin/main 的临时 worktree 里跑一遍那边自己的 check-docs，比较两边的 ERROR 行。
  - 有 main 上没有的错误（本分支引入的）：在 stdout 输出 {"decision": "block", "reason": …}，
    Claude Code 会把理由交给 Claude，让它先修好再结束。
  - 全是 main 上已有的：只输出 {"systemMessage": …} 提醒，不拦截，免得每轮都被别人的问题拦一次。
  - main 那边跑不出来（没有 origin/main 等），或输出里认不出 ERROR 行：照旧拦截，宁可多拦。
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
from pathlib import Path
from typing import Callable, TextIO

ROOT = Path(__file__).resolve().parents[2]
ANON_WORDS = ".anon-words"  # 本机的匿名检查词表，不进仓库；main 那边也要用同一份，否则匿名错误会被误判为新错误


def run_check_docs(root: Path = ROOT) -> subprocess.CompletedProcess:
    # Windows 上子进程默认按 GBK 输出，这里统一成 UTF-8，和下面的解码一致
    env = {**os.environ, "PYTHONIOENCODING": "utf-8"}
    return subprocess.run(
        [sys.executable, str(root / "scripts" / "check-docs.py")],
        cwd=root, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env,
    )


def error_lines(output: str) -> set[str]:
    return {line.strip() for line in output.splitlines() if line.startswith("ERROR")}


def _git(root: Path, *args: str) -> None:
    subprocess.run(["git", *args], cwd=root, capture_output=True, check=True)


def main_errors(root: Path = ROOT) -> set[str] | None:
    """在 origin/main 的临时 worktree 里跑那边自己的 check-docs，返回 ERROR 行；跑不出来时返回 None。"""
    holder = Path(tempfile.mkdtemp(prefix="check-docs-main-"))
    tree = holder / "main"
    try:
        _git(root, "worktree", "add", "--detach", "-q", str(tree), "origin/main")
    except (OSError, subprocess.CalledProcessError):
        shutil.rmtree(holder, ignore_errors=True)
        return None
    try:
        if (root / ANON_WORDS).is_file():
            shutil.copyfile(root / ANON_WORDS, tree / ANON_WORDS)
        return error_lines(run_check_docs(tree).stdout)
    except OSError:
        return None
    finally:
        subprocess.run(["git", "worktree", "remove", "--force", str(tree)], cwd=root, capture_output=True)
        shutil.rmtree(holder, ignore_errors=True)
        subprocess.run(["git", "worktree", "prune"], cwd=root, capture_output=True)


def already_blocked(raw: str) -> bool:
    try:
        payload = json.loads(raw) if raw.strip() else {}
    except json.JSONDecodeError:
        return False
    return isinstance(payload, dict) and payload.get("stop_hook_active") is True


def decide(output: str, baseline: Callable[[], set[str] | None]) -> dict[str, str]:
    errors = error_lines(output)
    known = baseline() if errors else None
    new = errors - known if known is not None else errors
    if not errors or new:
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
    stdout.write(json.dumps(decide(result.stdout + result.stderr, baseline), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run(sys.stdin, sys.stdout, run_check_docs))
