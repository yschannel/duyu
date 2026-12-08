"""术语抽取评测（--suite extract）：金标准展开、预测校验、F1 计算与报告。

运行（在仓库根目录）：
    uv run --no-project --python 3.12 python -m unittest discover -s eval/tests -v
样例全部是这里现写的合成段落，不是基准集。
"""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "scripts"))

from evallib.extract import (  # noqa: E402
    F1_BAR,
    gold_spans,
    load_predictions,
    load_segments,
    render_extract_report,
    score,
)
from evallib.terms import EvalError  # noqa: E402

SCRIPT = REPO_ROOT / "scripts" / "run-eval.py"

SEGMENTS = [
    {
        "id": "x-0001",
        "course": "数据结构",
        "role": "BODY",
        "text": "A binary heap is a complete binary tree. Each heap has a key.",
        "terms": ["binary heap", "complete binary tree", "binary tree", "heap", "key"],
    },
    {
        "id": "x-0002",
        "course": "数据结构",
        "role": "BODY",
        "text": "Let 𝑥 be a node; the node stores a key in O(n) time.",
        "terms": [{"surface": "node", "skip": [0]}, "key"],
    },
]


def _write(directory: Path, name: str, rows: list[dict[str, object]]) -> Path:
    path = directory / name
    path.write_text(
        "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows), encoding="utf-8"
    )
    return path


def _span(text: str, surface: str, nth: int = 0) -> dict[str, object]:
    start = -1
    for _ in range(nth + 1):
        start = text.index(surface, start + 1)
    return {"start": start, "end": start + len(surface), "surface": surface}


class GoldSpansTest(unittest.TestCase):
    def test_longest_first_and_all_occurrences(self) -> None:
        text = SEGMENTS[0]["text"]
        spans = gold_spans(text, SEGMENTS[0]["terms"])
        self.assertEqual(
            [text[s:e] for s, e in spans],
            ["binary heap", "complete binary tree", "heap", "key"],
        )

    def test_skip_and_supplementary_characters(self) -> None:
        text = SEGMENTS[1]["text"]
        spans = gold_spans(text, SEGMENTS[1]["terms"])
        self.assertEqual([text[s:e] for s, e in spans], ["node", "key"])
        self.assertEqual(spans[0][0], text.index("the node") + 4)

    def test_case_insensitive_whole_word(self) -> None:
        spans = gold_spans("Heaps and a heap; heapsort.", ["heap", "heaps"])
        self.assertEqual(spans, [(0, 5), (12, 16)])

    def test_surface_missing_from_text_is_an_error(self) -> None:
        with self.assertRaisesRegex(EvalError, "splay tree"):
            gold_spans("A heap.", ["splay tree"])

    def test_bad_skip_is_an_error(self) -> None:
        with self.assertRaisesRegex(EvalError, "skip"):
            gold_spans("A heap.", [{"surface": "heap", "skip": [3]}])


class LoadTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp())

    def test_rejects_duplicate_ids_and_missing_fields(self) -> None:
        dup = _write(self.tmp, "dup.jsonl", [SEGMENTS[0], SEGMENTS[0]])
        with self.assertRaisesRegex(EvalError, "重复"):
            load_segments(dup)
        bad = _write(self.tmp, "bad.jsonl", [{"id": "x", "text": "t"}])
        with self.assertRaisesRegex(EvalError, "terms"):
            load_segments(bad)

    def test_prediction_surface_must_match_text(self) -> None:
        items = load_segments(_write(self.tmp, "seg.jsonl", SEGMENTS))
        text = SEGMENTS[0]["text"]
        wrong = {**_span(text, "heap"), "surface": "keap"}
        rows = [{"id": "x-0001", "spans": [wrong]}, {"id": "x-0002", "spans": []}]
        with self.assertRaisesRegex(EvalError, "x-0001"):
            load_predictions(_write(self.tmp, "p.jsonl", rows), items)

    def test_prediction_for_every_segment_is_required(self) -> None:
        items = load_segments(_write(self.tmp, "seg.jsonl", SEGMENTS))
        with self.assertRaisesRegex(EvalError, "x-0002"):
            load_predictions(_write(self.tmp, "p.jsonl", [{"id": "x-0001", "spans": []}]), items)


class ScoreTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp())
        self.items = load_segments(_write(self.tmp, "seg.jsonl", SEGMENTS))

    def _score(self, rows: list[dict[str, object]]):  # noqa: ANN202
        return score(self.items, load_predictions(_write(self.tmp, "p.jsonl", rows), self.items))

    def test_exact_and_relaxed_f1(self) -> None:
        t0, t1 = SEGMENTS[0]["text"], SEGMENTS[1]["text"]
        rows = [
            {
                "id": "x-0001",
                "spans": [
                    _span(t0, "binary heap"),
                    _span(t0, "binary tree"),  # 与金标准 complete binary tree 重叠：宽松算对
                    _span(t0, "heap", 1),
                    _span(t0, "key"),
                ],
                "model_id": "m1",
                "prompt_version": "extract.v1",
            },
            {"id": "x-0002", "spans": [_span(t1, "node", 0)], "error": None},
        ]
        result = self._score(rows)
        # 金标准 6 个：binary heap、complete binary tree、heap、key、node（第 2 个）、key
        self.assertEqual((result.tp, result.fp, result.fn), (3, 2, 3))
        self.assertAlmostEqual(result.precision, 3 / 5)
        self.assertAlmostEqual(result.recall, 3 / 6)
        self.assertAlmostEqual(result.f1, 2 * 0.6 * 0.5 / 1.1)
        self.assertAlmostEqual(result.relaxed_precision, 4 / 5)
        self.assertAlmostEqual(result.relaxed_recall, 4 / 6)
        self.assertFalse(result.passed)
        report = render_extract_report(result)
        self.assertIn("binary tree", report)
        self.assertIn("x-0002", report)
        self.assertIn("extract.v1", report)

    def test_perfect_predictions_pass(self) -> None:
        rows = []
        for seg, item in zip(SEGMENTS, self.items, strict=True):
            spans = [{"start": s, "end": e, "surface": item.text[s:e]} for s, e in item.gold]
            rows.append({"id": seg["id"], "spans": spans})
        result = self._score(rows)
        self.assertEqual(result.f1, 1.0)
        self.assertTrue(result.passed)
        self.assertGreaterEqual(result.f1, F1_BAR)

    def test_error_rows_count_as_all_missed(self) -> None:
        rows = [
            {"id": "x-0001", "spans": [], "error": "UPSTREAM_UNAVAILABLE"},
            {"id": "x-0002", "spans": []},
        ]
        result = self._score(rows)
        self.assertEqual((result.tp, result.fp, result.fn), (0, 0, 6))
        self.assertEqual(result.f1, 0.0)
        self.assertIn("UPSTREAM_UNAVAILABLE", render_extract_report(result))


class RunEvalExtractTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp())
        self.bench = _write(self.tmp, "seg.jsonl", SEGMENTS)

    def _run(self, rows: list[dict[str, object]], *extra: str) -> subprocess.CompletedProcess[str]:
        pred = _write(self.tmp, "p.jsonl", rows)
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--suite", "extract", "--model", "fake",
             "--benchmark", str(self.bench), "--predictions", str(pred), *extra],
            capture_output=True, text=True, encoding="utf-8", check=False,
        )  # fmt: skip

    def test_exit_code_follows_f1_bar(self) -> None:
        empty = [{"id": "x-0001", "spans": []}, {"id": "x-0002", "spans": []}]
        report = self.tmp / "r.md"
        proc = self._run(empty, "--report", str(report))
        self.assertEqual(proc.returncode, 1, proc.stderr)
        self.assertIn("F1", report.read_text(encoding="utf-8"))

    def test_baseline_is_not_supported_for_extract(self) -> None:
        empty = [{"id": "x-0001", "spans": []}, {"id": "x-0002", "spans": []}]
        proc = self._run(empty, "--baseline", str(self.tmp / "b.json"))
        self.assertEqual(proc.returncode, 2)
        self.assertIn("extract", proc.stderr)


if __name__ == "__main__":
    unittest.main()
