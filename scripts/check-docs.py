#!/usr/bin/env python3
"""仓库规则自检：只用标准库，检查 AGENTS.md 第 8、9 节里能机器判断的规则。

用法：python3 scripts/check-docs.py
退出码：0 = 全部通过；1 = 有错误（逐条打印）。
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LINE_LIMITS = {"AGENTS.md": 200, "android/AGENTS.md": 40, "backend/AGENTS.md": 40}
ROW_LIMITS = {"docs/memory/status.md": 30, "docs/memory/lessons.md": 20}
# 这些目录里的文件按目录整体登记在 INDEX 中，不要求逐个列出
INDEXED_DIRS = ("docs/adr/", "docs/handoffs/", "docs/ai-logs/", "docs/research/", "docs/templates/")
HANDOFF_NAME = re.compile(r"^\d{4}-\d{2}-\d{2}-[\w.-]+-[\w一-鿿.-]+\.md$")
ANON_WORDS_FILE = ".anon-words"  # 每行一个不能出现的词（学校名、真实姓名等），本身不进仓库


def tracked_files() -> list[str]:
    result = subprocess.run(
        ["git", "ls-files", "--cached", "--others", "--exclude-standard"],
        cwd=ROOT, capture_output=True, text=True, check=True,
    )
    return [line for line in result.stdout.splitlines() if line]


def table_rows(text: str) -> int:
    rows = [line for line in text.splitlines() if line.startswith("|")]
    # 去掉表头和分隔行
    return max(0, len(rows) - 2)


def check_limits(errors: list[str]) -> None:
    for path, limit in LINE_LIMITS.items():
        file = ROOT / path
        if file.exists() and len(file.read_text(encoding="utf-8").splitlines()) > limit:
            errors.append(f"{path} 超过 {limit} 行")
    for path, limit in ROW_LIMITS.items():
        file = ROOT / path
        if file.exists() and table_rows(file.read_text(encoding="utf-8")) > limit:
            errors.append(f"{path} 的表格超过 {limit} 行，需要做记忆修剪")


def check_claude_pointers(errors: list[str], files: list[str]) -> None:
    for path in files:
        if Path(path).name == "CLAUDE.md":
            if (ROOT / path).read_text(encoding="utf-8").strip() != "@AGENTS.md":
                errors.append(f"{path} 应该只有一行 @AGENTS.md")


def check_index(errors: list[str], files: list[str]) -> None:
    index = (ROOT / "docs/INDEX.md").read_text(encoding="utf-8")
    for ref in sorted(set(re.findall(r"`(docs/[^`\s]+)`", index))):
        if not (ROOT / ref).exists():
            errors.append(f"docs/INDEX.md 引用了不存在的路径：{ref}")
    for path in files:
        if not path.startswith("docs/") or path == "docs/INDEX.md" or path.endswith(".gitkeep"):
            continue
        if path.startswith(INDEXED_DIRS):
            continue
        if f"`{path}`" not in index:
            errors.append(f"{path} 没有登记在 docs/INDEX.md")


def check_handoffs(errors: list[str], files: list[str]) -> None:
    for path in files:
        name = Path(path).name
        if path.startswith("docs/handoffs/") and name != ".gitkeep" and not HANDOFF_NAME.match(name):
            errors.append(f"交接记录文件名不符合 YYYY-MM-DD-<issue>-<主题>.md：{path}")


def check_anonymity(errors: list[str], files: list[str]) -> None:
    words_file = ROOT / ANON_WORDS_FILE
    if not words_file.exists():
        return
    words = [w.strip() for w in words_file.read_text(encoding="utf-8").splitlines() if w.strip()]
    for path in files:
        if path == ANON_WORDS_FILE:
            continue
        try:
            text = (ROOT / path).read_text(encoding="utf-8")
        except (UnicodeDecodeError, FileNotFoundError):
            continue
        for word in words:
            if word in text:
                errors.append(f"{path} 含有匿名检查词（见 {ANON_WORDS_FILE}）")
                break


def main() -> int:
    errors: list[str] = []
    files = tracked_files()
    check_limits(errors)
    check_claude_pointers(errors, files)
    check_index(errors, files)
    check_handoffs(errors, files)
    check_anonymity(errors, files)
    for error in errors:
        print(f"✗ {error}")
    if errors:
        return 1
    print(f"✓ 仓库规则自检通过（检查了 {len(files)} 个文件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
