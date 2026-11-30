#!/usr/bin/env python3
"""仓库规则自检：只用标准库，检查 AGENTS.md 第 8、9 节里能机器判断的规则。

用法：python3 scripts/check-docs.py
退出码：0 = 全部通过；1 = 有错误（逐条打印）。
输出只用 ASCII 标记（OK / ERROR），在 GBK 等非 UTF-8 终端里也不会因为符号编码失败。
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ROOT_AGENTS_LIMIT = 200
SUB_AGENTS_LIMIT = 40
RECORD_LIMITS = {"docs/memory/lessons.md": 20}
# status：docs/memory/status/ 下每个 PR 一个文件、一行记录；status.md 只放阶段与摘要（白名单）
STATUS_PATH = "docs/memory/status.md"
STATUS_DIR = "docs/memory/status/"
STATUS_LIMIT = 30
STATUS_MD_ALLOWED = ("#", ">", "**")  # status.md 每行只能是空行或以这些开头
# 只认 ASCII：\d 会匹配全角数字，所以写成 [0-9]；主题是分支名换出来的，可以以连字符开头
STATUS_NAME = re.compile(r"^([0-9]{4}-[0-9]{2}-[0-9]{2})-[a-z0-9-]+\.md$")
STATUS_ROW = re.compile(r"^\|\s*([0-9]{4}-[0-9]{2}-[0-9]{2})\s*\|.*\|$")
UNESCAPED_PIPE = re.compile(r"(?<!\\)\|")
INDEX_PATH = "docs/INDEX.md"
INDEX_ENTRY = re.compile(r"^\s*-\s+`(docs/[^`\s]+)`")
FENCE = re.compile(r"^\s{0,3}(`{3,}|~{3,})")
HANDOFF_NAME = re.compile(r"^\d{4}-\d{2}-\d{2}-[^-\s]+-[^\s]+\.md$")
ANON_WORDS_FILE = ".anon-words"  # 每行一个不能出现的词（学校名、真实姓名等），本身不进仓库


def repo_files() -> list[str]:
    """已跟踪和未忽略的新文件，按 NUL 分隔读取（不受 core.quotePath 影响），只保留工作树里实际存在的。"""
    result = subprocess.run(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
        cwd=ROOT, capture_output=True, check=True,
    )
    paths = {p.decode("utf-8") for p in result.stdout.split(b"\0") if p}
    # 软链接（包括指向不存在目标的悬空链接）也保留，交给 check_claude_pointers 判断
    return sorted(p for p in paths if (ROOT / p).is_file() or (ROOT / p).is_symlink())


def read_text(path: str) -> str | None:
    try:
        return (ROOT / path).read_text(encoding="utf-8")
    except (UnicodeDecodeError, OSError):
        return None


def table_records(text: str) -> int:
    rows = [line for line in text.splitlines() if line.lstrip().startswith("|")]
    return max(0, len(rows) - 2)  # 去掉表头和分隔行


def _status_files(files: list[str]) -> list[str]:
    return [p for p in files if p.startswith(STATUS_DIR) and Path(p).name != ".gitkeep"]


def status_record_count(files: list[str]) -> int:
    """status 目录下的记录文件数（status.md 里不允许有记录）。"""
    return len(_status_files(files))


def status_file_errors(path: str, text: str) -> list[str]:
    """一个 status 记录文件：直接放在 status 目录下，名为 YYYY-MM-DD-<小写主题>.md，
    只有一行至少四列的表格记录（\\| 不算分列），以换行结尾，行首日期与文件名一致。"""
    rel = path[len(STATUS_DIR):] if path.startswith(STATUS_DIR) else path
    if "/" in rel:
        return [f"status 记录文件必须直接放在 {STATUS_DIR} 下，不能放进子目录：{path}"]
    name_match = STATUS_NAME.match(rel)
    if not name_match:
        return [f"status 记录文件名不符合 YYYY-MM-DD-<小写字母、数字、连字符>.md：{path}"]
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    if len(lines) != 1:
        return [f"status 记录文件必须正好一行，实际 {len(lines)} 行：{path}"]
    if not text.endswith("\n"):
        return [f"status 记录文件必须以换行结尾（逐个 git show 拼接时才不会连成一行）：{path}"]
    row = STATUS_ROW.match(lines[0])
    if not row or len(UNESCAPED_PIPE.split(lines[0].strip("|"))) < 4:
        return [f"status 记录不是 | 日期 | issue | 状态 | 备注 | 格式的表格行：{path}"]
    if row.group(1) != name_match.group(1):
        return [f"status 记录的日期 {row.group(1)} 与文件名日期 {name_match.group(1)} 不一致：{path}"]
    return []


def status_md_errors(status_md: str) -> list[str]:
    """status.md 只放阶段、下一个节点和阶段摘要：每行只能是空行、# 标题、> 引用或 ** 开头的说明。"""
    bad = [
        i for i, line in enumerate(status_md.splitlines(), 1)
        if line.strip() and not line.startswith(STATUS_MD_ALLOWED)
    ]
    if bad:
        return [
            f"{STATUS_PATH} 第 {', '.join(map(str, bad))} 行不是空行、# 标题、> 引用或 ** 开头的阶段说明："
            f"记录要写成 {STATUS_DIR} 下的单独文件"
        ]
    return []


def check_status(errors: list[str], files: list[str]) -> None:
    for path in _status_files(files):
        errors.extend(status_file_errors(path, read_text(path) or ""))
    errors.extend(status_md_errors(read_text(STATUS_PATH) or ""))
    count = status_record_count(files)
    if count > STATUS_LIMIT:
        errors.append(f"status 记录共 {count} 条，超过 {STATUS_LIMIT} 条，需要做记忆修剪（压缩成阶段摘要）")


def check_limits(errors: list[str], files: list[str]) -> None:
    for path in files:
        if Path(path).name != "AGENTS.md":
            continue
        limit = ROOT_AGENTS_LIMIT if path == "AGENTS.md" else SUB_AGENTS_LIMIT
        text = read_text(path) or ""
        if len(text.splitlines()) > limit:
            errors.append(f"{path} 超过 {limit} 行")
    for path, limit in RECORD_LIMITS.items():
        text = read_text(path)
        if text is not None and table_records(text) > limit:
            errors.append(f"{path} 的表格超过 {limit} 条记录，需要做记忆修剪")


def check_claude_pointers(errors: list[str], files: list[str]) -> None:
    for path in files:
        if Path(path).name != "CLAUDE.md":
            continue
        if (ROOT / path).is_symlink():
            errors.append(f"{path} 是软链接，请改成只有一行 @AGENTS.md 的普通文件")
        elif (read_text(path) or "").strip() != "@AGENTS.md":
            errors.append(f"{path} 应该只有一行 @AGENTS.md")


def index_entries() -> tuple[set[str], list[str]]:
    """返回（文件条目，目录条目）。只认以 - `路径` 开头的行，正文里顺带提到的路径不算。"""
    text = read_text(INDEX_PATH) or ""
    entries: list[str] = []
    fence = ""  # 当前打开的围栏，如 "```" 或 "````"；空串表示不在围栏里
    for line in text.splitlines():
        if m := FENCE.match(line):
            marker = m.group(1)
            if not fence:
                fence = marker  # 打开围栏：围栏里的示例不算登记
            elif marker[0] == fence[0] and len(marker) >= len(fence) and not line.strip()[len(marker):]:
                fence = ""  # 只有同种字符、长度不短于开头、后面没有别的内容的行才能关闭
            continue
        if not fence and (m := INDEX_ENTRY.match(line)):
            entries.append(m.group(1))
    dirs = [e for e in entries if e.endswith("/")]
    return {e for e in entries if not e.endswith("/")}, dirs


def check_index(errors: list[str], files: list[str]) -> None:
    file_entries, dir_entries = index_entries()
    for entry in sorted(file_entries):
        if not (ROOT / entry).is_file():
            errors.append(f"{INDEX_PATH} 的条目指向不存在的文件：{entry}")
    for entry in dir_entries:
        if not (ROOT / entry).is_dir():
            errors.append(f"{INDEX_PATH} 的条目指向不存在的目录：{entry}")
    for path in files:
        if not path.startswith("docs/") or path == INDEX_PATH or path.endswith(".gitkeep"):
            continue
        if path in file_entries or any(path.startswith(d) for d in dir_entries):
            continue
        errors.append(f"{path} 没有登记在 {INDEX_PATH}（需要一个以 - `路径` 开头的条目，或所在目录的条目）")


def check_handoffs(errors: list[str], files: list[str]) -> None:
    for path in files:
        name = Path(path).name
        if path.startswith("docs/handoffs/") and name != ".gitkeep" and not HANDOFF_NAME.match(name):
            errors.append(f"交接记录文件名不符合 YYYY-MM-DD-<issue>-<主题>.md：{path}")


def check_anonymity(errors: list[str], files: list[str]) -> None:
    if not (ROOT / ANON_WORDS_FILE).exists():
        return
    words_text = read_text(ANON_WORDS_FILE)
    if words_text is None:
        errors.append(f"{ANON_WORDS_FILE} 存在但无法按 UTF-8 读取，匿名检查没有执行；请把它存成 UTF-8")
        return
    words = [w.strip() for w in words_text.splitlines() if w.strip()]
    for path in files:
        if path == ANON_WORDS_FILE:
            continue
        text = read_text(path)
        if text is None:
            continue  # 二进制文件或读不了的文件跳过
        if any(word in text for word in words):
            errors.append(f"{path} 含有匿名检查词（见 {ANON_WORDS_FILE}）")


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    errors: list[str] = []
    files = repo_files()
    check_limits(errors, files)
    check_status(errors, files)
    check_claude_pointers(errors, files)
    check_index(errors, files)
    check_handoffs(errors, files)
    check_anonymity(errors, files)
    for error in errors:
        print(f"ERROR {error}")
    if errors:
        print(f"FAILED {len(errors)} 个问题")
        return 1
    print(f"OK 仓库规则自检通过（检查了 {len(files)} 个文件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
