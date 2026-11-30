"""scripts/evallib 纯函数的表驱动测试：判对、85% 门槛、基线逐条比较。"""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[2] / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.baseline import Baseline, compare  # noqa: E402
from evallib.report import accuracy_pct, meets_bar  # noqa: E402
from evallib.terms import EvalError, FakeModel, is_correct  # noqa: E402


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


class AccuracyPctTest(unittest.TestCase):
    """显示的正确率向下截断到两位小数：不会把未达标的 84.996% 显示成 85.00%。"""

    def test_accuracy_pct(self) -> None:
        cases = [
            # (说明, 答对, 总数, 期望)
            ("84.996% 截断为 84.99", 21249, 25000, 84.99),
            ("85% 正好", 17, 20, 85.0),
            ("2/3", 2, 3, 66.66),
            ("8/9", 8, 9, 88.88),
            ("100%", 1, 1, 100.0),
            ("0%", 0, 3, 0.0),
        ]
        for name, correct, total, want in cases:
            with self.subTest(name):
                self.assertEqual(accuracy_pct(correct, total), want)
                # 显示值和门槛结论不能矛盾
                self.assertEqual(want >= 85, meets_bar(correct, total))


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


class FakeModelProvenanceTest(unittest.TestCase):
    """预测文件由真实适配器生成时带 model_id / prompt_version，报告和基线照实记录。"""

    def load(self, rows: list[dict]) -> FakeModel:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "pred.jsonl"
            path.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
            return FakeModel(path)

    def test_provenance(self) -> None:
        real = {"model_id": "deepseek-flash-0601", "prompt_version": "translate.v1"}
        cases = [
            # (说明, 预测行, 期望 model_id, 期望 prompt_version)
            ("旧格式", [{"id": "a", "output": "x"}], "fake:pred.jsonl", "—"),
            (
                "真实适配器",
                [{"id": "a", "output": "x", **real}, {"id": "b", "output": "", "error": "E"}],
                "deepseek-flash-0601（预测文件 pred.jsonl）",
                "translate.v1",
            ),
        ]
        for name, rows, want_model, want_prompt in cases:
            with self.subTest(name):
                model = self.load(rows)
                self.assertEqual(model.model_id, want_model)
                self.assertEqual(model.prompt_version, want_prompt)

    def test_mixed_provenance_rejected(self) -> None:
        cases = [
            ("两个模型", [("m1", "p"), ("m2", "p")]),
            ("两个提示词版本", [("m", "p1"), ("m", "p2")]),
            ("只有 model_id", [("m", None)]),
            ("不是字符串", [(3, "p")]),
        ]
        for name, pairs in cases:
            with self.subTest(name):
                rows = []
                for i, (model_id, prompt) in enumerate(pairs):
                    row: dict = {"id": f"r{i}", "output": "x", "model_id": model_id}
                    if prompt is not None:
                        row["prompt_version"] = prompt
                    rows.append(row)
                with self.assertRaises(EvalError):
                    self.load(rows)

    def test_ambiguous_predictions_rejected(self) -> None:
        """Codex 第 1 轮阻塞③：同一 id 两行、或带来源与不带来源的答案混在一起，都不能打分。"""
        real = {"model_id": "deepseek-flash", "prompt_version": "translate.v1"}
        cases = [
            ("重复 id（旧格式）", [{"id": "a", "output": "x"}, {"id": "a", "output": "y"}]),
            (
                "重复 id：先带来源，再不带来源",
                [{"id": "a", "output": "x", **real}, {"id": "a", "output": "y"}],
            ),
            (
                "带来源的文件里混进不带来源的答案",
                [{"id": "a", "output": "x", **real}, {"id": "b", "output": "y"}],
            ),
        ]
        for name, rows in cases:
            with self.subTest(name), self.assertRaises(EvalError):
                self.load(rows)

    def test_error_rows_and_blank_provenance(self) -> None:
        """Codex 第 2 轮阻塞②：失败记录不能带答案；来源字段不能是空白。"""
        real = {"model_id": "deepseek-flash", "prompt_version": "translate.v1"}
        cases = [
            (
                "失败记录带非空答案",
                [{"id": "a", "output": "x", **real}, {"id": "b", "output": "y", "error": "E"}],
            ),
            ("model_id 为空白", [{"id": "a", "output": "x", "model_id": " ", "prompt_version": "p"}]),
            (
                "prompt_version 为空",
                [{"id": "a", "output": "x", "model_id": "m", "prompt_version": ""}],
            ),
            ("error 不是字符串", [{"id": "a", "output": "", "error": 3}]),
        ]
        for name, rows in cases:
            with self.subTest(name), self.assertRaises(EvalError):
                self.load(rows)
