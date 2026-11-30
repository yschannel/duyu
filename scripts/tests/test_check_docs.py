"""scripts/check-docs.py 中 status 记录规则的行为测试（只用标准库）。

python -m unittest discover -s scripts/tests -v
"""

import importlib.util
import unittest
from pathlib import Path

_PATH = Path(__file__).resolve().parents[1] / "check-docs.py"
_SPEC = importlib.util.spec_from_file_location("check_docs", _PATH)
assert _SPEC and _SPEC.loader
check_docs = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(check_docs)

DIR = "docs/memory/status/"
ROW = "| 2026-11-30 | T-09b | 已实现 | 备注 |"


class StatusFileTest(unittest.TestCase):
    CASES = [
        # (说明, 文件名, 内容, 是否合规)
        ("一行合规记录", "2026-11-30-t-09b.md", ROW + "\n", True),
        ("没有结尾换行也合规", "2026-11-30-t-09b.md", ROW, True),
        ("前后空行不算", "2026-11-30-t-09b.md", "\n" + ROW + "\n\n", True),
        ("备注里有反引号和斜杠", "2026-11-30-check-pr.md", "| 2026-11-30 | 规则 | 已测试 | `a/b` 与 `c` |", True),
        ("文件名没有日期", "t-09b.md", ROW, False),
        ("文件名日期后没有主题", "2026-11-30.md", ROW, False),
        ("文件名有大写", "2026-11-30-T-09b.md", ROW, False),
        ("文件名有中文", "2026-11-30-排期.md", ROW, False),
        ("文件名有空格", "2026-11-30-t 09b.md", ROW, False),
        ("不是 .md", "2026-11-30-t-09b.txt", ROW, False),
        ("空文件", "2026-11-30-t-09b.md", "\n", False),
        ("两行记录", "2026-11-30-t-09b.md", ROW + "\n" + ROW + "\n", False),
        ("不是表格行", "2026-11-30-t-09b.md", "2026-11-30 T-09b 已实现", False),
        ("少于四列", "2026-11-30-t-09b.md", "| 2026-11-30 | T-09b | 已实现 |", False),
        ("行内日期与文件名不一致", "2026-11-30-t-09b.md", ROW.replace("11-30", "12-01"), False),
        ("行内日期格式不对", "2026-11-30-t-09b.md", ROW.replace("2026-11-30", "11/30"), False),
    ]

    def test_cases(self) -> None:
        for name, filename, text, ok in self.CASES:
            with self.subTest(name):
                errors = check_docs.status_file_errors(DIR + filename, text)
                self.assertEqual(errors == [], ok, errors)

    def test_error_names_the_file(self) -> None:
        errors = check_docs.status_file_errors(DIR + "t-09b.md", ROW)
        self.assertTrue(errors)
        self.assertTrue(all("t-09b.md" in e for e in errors))


class StatusCountTest(unittest.TestCase):
    TABLE = "# 当前状态\n\n| 日期 | issue | 状态 | 备注 |\n|---|---|---|---|\n" + (ROW + "\n") * 3

    def test_counts_table_rows_and_files(self) -> None:
        files = [DIR + "2026-11-30-a.md", DIR + "2026-12-01-b.md", DIR + ".gitkeep", "docs/other.md"]
        self.assertEqual(check_docs.status_record_count(self.TABLE, files), 5)

    def test_empty_directory(self) -> None:
        self.assertEqual(check_docs.status_record_count(self.TABLE, [DIR + ".gitkeep"]), 3)


if __name__ == "__main__":
    unittest.main()
