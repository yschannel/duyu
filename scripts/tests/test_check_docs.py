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
NL = "\n"


class StatusFileTest(unittest.TestCase):
    CASES = [
        # (说明, 相对 status 目录的路径, 内容, 是否合规)
        ("一行合规记录", "2026-11-30-t-09b.md", ROW + NL, True),
        ("前后空行不算", "2026-11-30-t-09b.md", NL + ROW + NL + NL, True),
        ("备注里有反引号和斜杠", "2026-11-30-check-pr.md", "| 2026-11-30 | 规则 | 已测试 | `a/b` 与 `c` |" + NL, True),
        ("备注里有转义竖线的四列", "2026-11-30-t-09b.md", r"| 2026-11-30 | T-09b | 已实现 | a \| b |" + NL, True),
        ("没有结尾换行", "2026-11-30-t-09b.md", ROW, False),
        ("在子目录里", "sub/2026-11-30-t-09b.md", ROW + NL, False),
        ("在中文子目录里", "记录/2026-11-30-t-09b.md", ROW + NL, False),
        ("转义竖线凑出的三列", "2026-11-30-t-09b.md", r"| 2026-11-30 | a \| b | c |" + NL, False),
        ("文件名没有日期", "t-09b.md", ROW + NL, False),
        ("文件名日期后没有主题", "2026-11-30.md", ROW + NL, False),
        ("文件名有大写", "2026-11-30-T-09b.md", ROW + NL, False),
        ("文件名有中文", "2026-11-30-排期.md", ROW + NL, False),
        ("文件名有空格", "2026-11-30-t 09b.md", ROW + NL, False),
        ("文件名用全角数字", "２０２６-11-30-wide.md", ROW.replace("2026", "２０２６") + NL, False),
        ("行内日期用全角数字", "2026-11-30-wide.md", ROW.replace("2026", "２０２６") + NL, False),
        ("文件名有点和下划线", "2026-11-30-docs-status_fix.v2.md", ROW + NL, False),
        ("分支名换名后点和下划线变连字符", "2026-11-30-docs-status-fix-v2.md", ROW + NL, True),
        ("分支名以下划线开头换名后以连字符开头", "2026-11-30--docs-fix.md", ROW + NL, True),
        ("不是 .md", "2026-11-30-t-09b.txt", ROW + NL, False),
        ("空文件", "2026-11-30-t-09b.md", NL, False),
        ("两行记录", "2026-11-30-t-09b.md", ROW + NL + ROW + NL, False),
        ("不是表格行", "2026-11-30-t-09b.md", "2026-11-30 T-09b 已实现" + NL, False),
        ("少于四列", "2026-11-30-t-09b.md", "| 2026-11-30 | T-09b | 已实现 |" + NL, False),
        ("行内日期与文件名不一致", "2026-11-30-t-09b.md", ROW.replace("11-30", "12-01") + NL, False),
        ("行内日期格式不对", "2026-11-30-t-09b.md", ROW.replace("2026-11-30", "11/30") + NL, False),
    ]

    def test_cases(self) -> None:
        for name, rel, text, ok in self.CASES:
            with self.subTest(name):
                errors = check_docs.status_file_errors(DIR + rel, text)
                self.assertEqual(errors == [], ok, errors)

    def test_error_names_the_file(self) -> None:
        errors = check_docs.status_file_errors(DIR + "t-09b.md", ROW + NL)
        self.assertTrue(errors)
        self.assertTrue(all("t-09b.md" in e for e in errors))


class StatusCountTest(unittest.TestCase):
    def test_counts_record_files_only(self) -> None:
        files = [DIR + "2026-11-30-a.md", DIR + "2026-12-01-b.md", DIR + ".gitkeep", "docs/other.md"]
        self.assertEqual(check_docs.status_record_count(files), 2)

    def test_empty_directory(self) -> None:
        self.assertEqual(check_docs.status_record_count([DIR + ".gitkeep"]), 0)


class StatusMdTest(unittest.TestCase):
    """status.md 白名单：每行只能是空行、# 标题、> 引用或 ** 开头的阶段说明。"""

    def test_allowed_lines_pass(self) -> None:
        text = "# 当前状态\n\n> 说明 | 里有竖线也行\n\n**阶段**：第 2 周\n\n**上一阶段**：摘要\n## 小节\n"
        self.assertEqual(check_docs.status_md_errors(text), [])

    def test_other_lines_fail(self) -> None:
        cases = [
            ("带首尾竖线的表格行", ROW + NL),
            ("没有首尾竖线的表格", "日期 | issue | 状态 | 备注\n---|---|---|---\n2026-11-30 | x | y | z\n"),
            ("缩进的表格行", "  " + ROW + NL),
            ("列表", "- 2026-11-30 T-09b 已实现\n"),
            ("代码块", "```\n| a | b |\n```\n"),
            ("普通段落", "2026-11-30 T-09b 已实现\n"),
        ]
        for name, text in cases:
            with self.subTest(name):
                errors = check_docs.status_md_errors("# 当前状态\n\n" + text)
                self.assertTrue(errors)
                self.assertTrue(any("docs/memory/status/" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
