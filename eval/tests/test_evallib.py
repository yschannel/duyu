"""scripts/evallib 纯函数的表驱动测试：判对、85% 门槛、基线逐条比较。"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[2] / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.baseline import Baseline, compare  # noqa: E402
from evallib.report import meets_bar  # noqa: E402
from evallib.terms import is_correct  # noqa: E402


class MeetsBarTest(unittest.TestCase):
    """正确率 ≥ 85.00% 才算达标，用整数比较，不受浮点误差影响。"""

    def test_meets_bar(self) -> None:
        cases = [
            # (说明, 答对, 总数, 期望)
            ("84.99%", 8499, 10000, False),
            ("85.00% 正好达标", 17, 20, True),
            ("85.00%（大样本）", 8500, 10000, True),
            ("50 条里错 8 条 = 84%", 42, 50, False),
            ("50 条里错 7 条 = 86%", 43, 50, True),
            ("100%", 20, 20, True),
            ("0%", 0, 1, False),
        ]
        for name, correct, total, want in cases:
            with self.subTest(name):
                self.assertEqual(meets_bar(correct, total), want)


class CompareTest(unittest.TestCase):
    """新增失败 = 本次失败 ∩ 基线通过；已修复 = 本次通过 ∩ 基线失败。"""

    def test_compare(self) -> None:
        base = Baseline(
            accuracy_pct=50.0, passed_ids=frozenset({"a", "b"}), failed_ids=frozenset({"c", "d"})
        )
        cases = [
            # (说明, 本次通过, 本次失败, 期望新增失败, 期望已修复, 期望基线没有)
            ("完全一致", {"a", "b"}, {"c", "d"}, [], [], []),
            ("a 退步", {"b"}, {"a", "c", "d"}, ["a"], [], []),
            ("c 修复", {"a", "b", "c"}, {"d"}, [], ["c"], []),
            ("新条目失败不算新增失败", {"a", "b"}, {"c", "d", "e"}, [], [], ["e"]),
            ("新条目通过", {"a", "b", "e"}, {"c", "d"}, [], [], ["e"]),
            ("同时退步和修复", {"b", "c"}, {"a", "d"}, ["a"], ["c"], []),
            ("基线条目被删掉不报错", {"a"}, {"c"}, [], [], []),
        ]  # fmt: skip
        for name, passed, failed, want_new, want_fixed, want_unknown in cases:
            with self.subTest(name):
                diff = compare(base, passed, failed)
                self.assertEqual(sorted(diff.new_failures), want_new)
                self.assertEqual(sorted(diff.fixed), want_fixed)
                self.assertEqual(sorted(diff.not_in_baseline), want_unknown)

    def test_legacy_baseline_has_no_diff(self) -> None:
        legacy = Baseline(accuracy_pct=80.0, passed_ids=None, failed_ids=None)
        self.assertIsNone(compare(legacy, {"a"}, {"b"}))


class JudgeTest(unittest.TestCase):
    """判对规则：规范化后与 accepted 中任意一项精确相等。"""

    def test_is_correct(self) -> None:
        cases = [
            # (说明, 模型输出, 可接受译法, 期望)
            ("完全一致", "内核", ["内核"], True),
            ("命中第二个可接受译法", "页面", ["页", "页面"], True),
            ("首尾空白", "  堆\n", ["堆"], True),
            ("英文大小写", "cache 行", ["Cache 行"], True),
            ("全角字母", "Ｃａｃｈｅ 行", ["Cache 行"], True),
            ("中间多个空格", "Cache   行", ["Cache 行"], True),
            ("歧义术语译错", "内核", ["核", "零空间"], False),
            ("只是包含不算对", "哈希表结构", ["哈希表"], False),
            ("空输出", "", ["学习率"], False),
        ]
        for name, output, accepted, want in cases:
            with self.subTest(name):
                self.assertEqual(is_correct(output, accepted), want)


if __name__ == "__main__":
    unittest.main()
