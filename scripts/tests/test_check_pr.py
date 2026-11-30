"""scripts/check-pr.py 的行为测试（只用标准库）：python -m unittest discover -s scripts/tests -v"""

import importlib.util
import unittest
from pathlib import Path

_PATH = Path(__file__).resolve().parents[1] / "check-pr.py"
_SPEC = importlib.util.spec_from_file_location("check_pr", _PATH)
assert _SPEC and _SPEC.loader
check_pr = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(check_pr)

SCHEDULE = """
| ID | 档位 | 内容 | 验收 | 依赖 | 工时 | 旧号 |
|---|---|---|---|---|---|---|
| T-08 | 必 **[人]** | 标注基准 | … | — | 5 | — |
| T-09a | 必 | 评测脚本健壮性 | … | T-07 | 2 | — |
| T-09 | 必 | 术语约束翻译 | … | T-09a | 6 | A-07 |
| T-22b | 必 **[人]** | 带后缀的人工任务 | … | — | 1 | — |
| T-9 | 必 **[人]** | 编号不合规的行 | … | — | 1 | — |

| ID | 内容 | 工时 | 旧号 |
|---|---|---|---|
| T-09b | 术语约束翻译 v2 | 5 | — |
"""


class HumanTasksTest(unittest.TestCase):
    def test_parses_plain_and_suffixed_ids(self) -> None:
        self.assertEqual(check_pr.human_tasks(SCHEDULE), {"T-08", "T-22b"})


class CheckTest(unittest.TestCase):
    HUMAN = check_pr.human_tasks(SCHEDULE)

    CASES = [
        # (说明, 标题, 正文, 退出码)
        ("纯数字 agent 任务写 Closes", "[T-09] 翻译", "Closes #46", 0),
        ("带后缀 agent 任务写 Closes", "[T-09a] 评测", "Closes #45", 0),
        ("带后缀 agent 任务写 Refs", "[T-09b] v2", "Refs #53", 0),
        ("纯数字 [人] 任务写 Closes", "[T-08] 标注", "Closes #40", 1),
        ("纯数字 [人] 任务写 Refs", "[T-08] 标注", "Refs #40", 0),
        ("带后缀 [人] 任务写 Fixes", "[T-22b] 验收", "fixes: owner/repo#9", 1),
        ("带后缀 [人] 任务写 Refs", "[T-22b] 验收", "Refs #9", 0),
        ("非 T 任务的文档 PR", "排期：新增 T-09b", "Closes #53", 0),
        ("编号后多空格不算任务", "[T-22b ] 验收", "Closes #9", 0),
        ("一位数编号不算任务", "[T-9] 验收", "Closes #9", 0),
        ("大写后缀不算任务", "[T-22B] 验收", "Closes #9", 0),
        ("两个字母后缀不算任务", "[T-22bb] 验收", "Closes #9", 0),
    ]

    def test_cases(self) -> None:
        for name, title, body, code in self.CASES:
            with self.subTest(name):
                self.assertEqual(check_pr.check(title, body, self.HUMAN)[0], code)

    def test_task_id_with_suffix_is_reported(self) -> None:
        _, message = check_pr.check("[T-22b] 验收", "Closes #9", self.HUMAN)
        self.assertIn("T-22b", message)


if __name__ == "__main__":
    unittest.main()
