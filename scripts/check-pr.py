#!/usr/bin/env python3
"""PR 规则检查：[人] 任务的配套 PR 不能用会自动关闭 issue 的写法。

[人] 任务（排期表里带 [人] 标记的，如 T-08、T-22、T-23）要由人验收后手动关闭 issue。
如果 PR 正文写了 Closes / Fixes / Resolves #N，合并时 GitHub 会自动把 issue 关成 completed，
下一步推荐就会把它算作已完成，跳过人工验收（见 docs/templates/NEXT-STEP.md）。

用法：PR_TITLE="..." PR_BODY="..." python3 scripts/check-pr.py
退出码：0 = 通过；1 = 违反规则。CI 在 .github/workflows/check-pr.yml 中运行。
"""

from __future__ import annotations

import os
import re
import sys
from collections.abc import Callable
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCHEDULE = ROOT / "docs/plan/beta-0.1-issues.md"
# T 号：两位数字，可带一个小写字母后缀（如 T-09a，由 T-09 拆出）
TASK_ID = r"T-\d{2}[a-z]?"
TITLE_TASK = re.compile(rf"^\[({TASK_ID})\]")
# GitHub 会识别的关闭关键词，不区分大小写，关键词后可带冒号，可带 owner/repo 前缀
CLOSING = re.compile(
    r"\b(close[sd]?|fix(?:e[sd])?|resolve[sd]?)\b:?\s+(?:[\w.-]+/[\w.-]+)?#\d+",
    re.IGNORECASE,
)


def human_tasks(schedule: str) -> set[str]:
    """排期表文本里，任务行中带 [人] 标记的 T 号。"""
    tasks: set[str] = set()
    for line in schedule.splitlines():
        cells = [c.strip() for c in line.split("|")]
        if len(cells) > 2 and re.fullmatch(TASK_ID, cells[1]) and "[人]" in line:
            tasks.add(cells[1])
    return tasks


def check(title: str, body: str, load_human: Callable[[], set[str]]) -> tuple[int, str]:
    """返回（退出码, 说明）。标题像任务时才调用 load_human 读排期表；非任务 PR 不读文件。"""
    match = TITLE_TASK.match(title)
    if not match:
        return 0, "OK 不是 [T-xx] 任务的 PR，跳过"
    task = match.group(1)
    if task not in load_human():
        return 0, f"OK {task} 是 agent 任务，可以使用 Closes #"
    found = [m.group(0) for m in CLOSING.finditer(body)]
    if found:
        return 1, (
            f"ERROR {task} 是 [人] 任务，PR 正文不能写 {', '.join(found)}：合并时会自动关闭 issue、跳过人工验收。\n"
            "ERROR 请把它改成 Refs #<issue编号>；验收后由人在 issue 页面点 \"Close as completed\"。"
        )
    return 0, f"OK {task} 是 [人] 任务，PR 没有自动关闭 issue 的写法"


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    title = os.environ.get("PR_TITLE", "")
    body = os.environ.get("PR_BODY", "") or ""
    code, message = check(title, body, lambda: human_tasks(SCHEDULE.read_text(encoding="utf-8")))
    print(message)
    return code


if __name__ == "__main__":
    sys.exit(main())
