#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：什么都不输出。
- 不通过，且有错误行提到本分支改过的文件（相对 origin/main 的分叉点，含未提交和未跟踪的文件）：
  在 stdout 输出 {"decision": "block", "reason": <check-docs 的输出>}，Claude Code 会把理由交给 Claude，让它先修好再结束。
- 不通过，但错误全是 main 上已有的：只输出 {"systemMessage": …} 提醒，不拦截，免得每轮都被别人的问题拦一次。
- 判断不出改过哪些文件（没有 origin/main 等），或输出里认不出 ERROR 行：照旧拦截，宁可多拦。
- stdin 里 stop_hook_active 为 true（这一轮已经被拦过一次）：直接放行，避免反复拦截。
脚本自己的退出码永远是 0：拦截只靠 JSON 表达。.claude/settings.json 里的命令再把启动器（uv）的
任何失败统一改成退出码 1，于是"退出码 2 = 拦截"这条路完全不用，启动失败只会作为非阻塞错误报告出来。
只用标准库。
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
from pathlib import Path
from typing import Callable, TextIO

ROOT = Path(__file__).resolve().parents[2]
CHECK_DOCS = ROOT / "scripts" / "check-docs.py"


def run_check_docs() -> subprocess.CompletedProcess:
    # Windows 上子进程默认按 GBK 输出，这里统一成 UTF-8，和下面的解码一致
    env = {**os.environ, "PYTHONIOENCODING": "utf-8"}
    return subprocess.run(
        [sys.executable, str(CHECK_DOCS)],
        cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env,
    )


def already_blocked(raw: str) -> bool:
    try:
        payload = json.loads(raw) if raw.strip() else {}
    except json.JSONDecodeError:
        return False
    return isinstance(payload, dict) and payload.get("stop_hook_active") is True


def _git_lines(root: Path, *args: str) -> list[str]:
    result = subprocess.run(
        ["git", *args], cwd=root, capture_output=True, text=True, encoding="utf-8", check=True,
    )
    return [line for line in result.stdout.splitlines() if line]


def changed_paths(root: Path = ROOT) -> set[str] | None:
    """本分支相对 origin/main 分叉点改过的文件（已提交、未提交、已删除、未跟踪）；判断不出时返回 None。"""
    try:
        base = _git_lines(root, "merge-base", "HEAD", "origin/main")[0]
        tracked = _git_lines(root, "-c", "core.quotePath=false", "diff", "--name-only", base)
        untracked = _git_lines(root, "-c", "core.quotePath=false", "ls-files", "--others", "--exclude-standard")
    except (OSError, subprocess.CalledProcessError, IndexError):
        return None
    return set(tracked) | set(untracked)


def caused_here(output: str, changed: set[str] | None) -> bool:
    """有没有错误是本分支引入的。判断不出时按"是"处理。"""
    errors = [line for line in output.splitlines() if line.startswith("ERROR")]
    if changed is None or not errors:
        return True
    return any(path in line for line in errors for path in changed)


def run(
    stdin: TextIO,
    stdout: TextIO,
    check: Callable[[], subprocess.CompletedProcess],
    changed: Callable[[], set[str] | None] = changed_paths,
) -> int:
    if already_blocked(stdin.read()):
        return 0
    result = check()
    if result.returncode == 0:
        return 0
    output = result.stdout + result.stderr
    if caused_here(output, changed()):
        message = {"decision": "block", "reason": "scripts/check-docs.py 没有通过，请先修好再结束：\n" + output}
    else:
        message = {"systemMessage": "check-docs 没有通过，但错误都不涉及本分支改过的文件（main 上已有），没有拦截：\n" + output}
    stdout.write(json.dumps(message, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run(sys.stdin, sys.stdout, run_check_docs))
