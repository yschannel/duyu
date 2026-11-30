#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：退出码 0，什么都不输出。
- 不通过：把 check-docs 的输出写到 stderr，退出码 2。Claude Code 会把 stderr 交给 Claude，让它先修好再结束。
- stdin 里 stop_hook_active 为 true（这一轮已经被拦过一次）：直接放行，避免反复拦截。
只用标准库；配置见 .claude/settings.json。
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


def run(stdin: TextIO, stderr: TextIO, check: Callable[[], subprocess.CompletedProcess]) -> int:
    if already_blocked(stdin.read()):
        return 0
    result = check()
    if result.returncode == 0:
        return 0
    stderr.write("scripts/check-docs.py 没有通过，请先修好再结束：\n")
    stderr.write(result.stdout)
    stderr.write(result.stderr)
    return 2


if __name__ == "__main__":
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run(sys.stdin, sys.stderr, run_check_docs))
