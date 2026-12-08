"""术语抽取评测（`run-eval.py --suite extract`）：段落标注集、预测文件、F1 与报告。

格式见 eval/README.md"抽取段落标注集"一节。要点：
- 金标准只写术语的原文写法（`terms`），偏移由本模块按"整词、不分大小写、空白宽松、
  最长优先、互不重叠"展开，规则与线上 `backend/app/terms/matcher.py` 一致；
  `{"surface": ..., "skip": [k]}` 排除第 k 次出现（从 0 数）；
- 偏移一律是 Python 码点下标（评测内部两边都在 Python 里算，不经 HTTP，不用 UTF-16）；
- 主指标：出现位置 (start, end) 完全一致的 micro P / R / F1；宽松指标（有重叠就算）只作参考。
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from pathlib import Path

from evallib.terms import EvalError

F1_BAR = 0.75
_BEFORE = r"(?<![A-Za-z0-9\-])"
_AFTER = r"(?![A-Za-z0-9\-])"
_GAP = r"[^\S\x85]+"

Span = tuple[int, int]


@dataclass(frozen=True)
class SegmentItem:
    id: str
    course: str
    role: str
    text: str
    gold: tuple[Span, ...]


@dataclass(frozen=True)
class Prediction:
    spans: tuple[Span, ...]
    model_id: str | None
    prompt_version: str | None
    error: str | None


@dataclass
class ItemScore:
    item: SegmentItem
    prediction: Prediction
    false_positives: list[Span] = field(default_factory=list)
    false_negatives: list[Span] = field(default_factory=list)


@dataclass(frozen=True)
class ExtractResult:
    benchmark: Path
    items: tuple[ItemScore, ...]
    tp: int
    fp: int
    fn: int
    relaxed_tp_pred: int
    relaxed_tp_gold: int

    @property
    def precision(self) -> float:
        return _ratio(self.tp, self.tp + self.fp)

    @property
    def recall(self) -> float:
        return _ratio(self.tp, self.tp + self.fn)

    @property
    def f1(self) -> float:
        return _f1(self.precision, self.recall)

    @property
    def relaxed_precision(self) -> float:
        return _ratio(self.relaxed_tp_pred, self.tp + self.fp)

    @property
    def relaxed_recall(self) -> float:
        return _ratio(self.relaxed_tp_gold, self.tp + self.fn)

    @property
    def relaxed_f1(self) -> float:
        return _f1(self.relaxed_precision, self.relaxed_recall)

    @property
    def passed(self) -> bool:
        return self.f1 >= F1_BAR


def _ratio(a: int, b: int) -> float:
    return a / b if b else 0.0


def _f1(p: float, r: float) -> float:
    return 2 * p * r / (p + r) if p + r else 0.0


def _pattern(surface: str) -> re.Pattern[str]:
    body = _GAP.join(re.escape(word) for word in surface.split())
    return re.compile(f"{_BEFORE}{body}{_AFTER}", re.IGNORECASE)


def _overlaps(a: Span, b: Span) -> bool:
    return a[0] < b[1] and b[0] < a[1]


def _term_spec(term: object) -> tuple[str, frozenset[int]]:
    if isinstance(term, str) and term.strip():
        return term, frozenset()
    if isinstance(term, dict) and isinstance(term.get("surface"), str) and term["surface"].strip():
        skip = term.get("skip", [])
        if not isinstance(skip, list) or not all(
            isinstance(k, int) and not isinstance(k, bool) and k >= 0 for k in skip
        ):
            raise EvalError(f"{term['surface']!r} 的 skip 必须是非负整数列表")
        return term["surface"], frozenset(skip)
    raise EvalError(f"terms 里的 {term!r} 既不是非空字符串，也不是 {{surface, skip}}")


def gold_spans(text: str, terms: list[object]) -> list[Span]:
    """把金标准写法展开成按位置排序、互不重叠的出现位置（长的优先）。"""
    candidates: list[Span] = []
    for term in terms:
        surface, skip = _term_spec(term)
        found = [(m.start(), m.end()) for m in _pattern(surface).finditer(text)]
        if not found:
            raise EvalError(f"{surface!r} 在段落里找不到（整词、不分大小写）")
        if skip and max(skip) >= len(found):
            raise EvalError(f"{surface!r} 只出现 {len(found)} 次，skip {sorted(skip)} 越界")
        candidates += [span for k, span in enumerate(found) if k not in skip]
    kept: list[Span] = []
    for span in sorted(set(candidates), key=lambda s: (s[0] - s[1], s[0])):
        if not any(_overlaps(span, other) for other in kept):
            kept.append(span)
    return sorted(kept)


def _read_jsonl(path: Path, what: str) -> list[dict[str, object]]:
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except (OSError, UnicodeDecodeError) as exc:
        raise EvalError(f"{what} {path} 读不到或不是 UTF-8：{exc}") from exc
    rows = []
    for number, line in enumerate(lines, 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except ValueError as exc:
            raise EvalError(f"{what} {path} 第 {number} 行不是 JSON：{exc}") from exc
        if not isinstance(row, dict):
            raise EvalError(f"{what} {path} 第 {number} 行不是 JSON 对象")
        rows.append(row)
    return rows


def _string(row: dict[str, object], key: str, where: str) -> str:
    value = row.get(key)
    if not isinstance(value, str) or not value:
        raise EvalError(f"{where} 缺少非空字符串字段 {key}")
    return value


def load_segments(path: Path) -> list[SegmentItem]:
    items: list[SegmentItem] = []
    seen: set[str] = set()
    for number, row in enumerate(_read_jsonl(path, "标注集"), 1):
        where = f"标注集第 {number} 条"
        item_id = _string(row, "id", where)
        if item_id in seen:
            raise EvalError(f"{where}：id {item_id!r} 重复")
        seen.add(item_id)
        text = _string(row, "text", where)
        terms = row.get("terms")
        if not isinstance(terms, list):
            raise EvalError(f"{where}（{item_id}）缺少 terms 列表")
        try:
            gold = gold_spans(text, terms)
        except EvalError as exc:
            raise EvalError(f"{where}（{item_id}）：{exc}") from exc
        course = row.get("course") if isinstance(row.get("course"), str) else ""
        role = row.get("role") if isinstance(row.get("role"), str) else "BODY"
        items.append(SegmentItem(item_id, course, role, text, tuple(gold)))  # type: ignore[arg-type]
    if not items:
        raise EvalError(f"标注集 {path} 是空的")
    return items


def _pred_spans(row: dict[str, object], item: SegmentItem) -> tuple[Span, ...]:
    raw = row.get("spans")
    if not isinstance(raw, list):
        raise EvalError(f"预测 {item.id} 缺少 spans 列表")
    spans: list[Span] = []
    for span in raw:
        ok = isinstance(span, dict) and all(
            isinstance(span.get(k), int) and not isinstance(span.get(k), bool)
            for k in ("start", "end")
        )
        if not ok or not 0 <= span["start"] < span["end"] <= len(item.text):  # type: ignore[index]
            raise EvalError(f"预测 {item.id} 的出现位置 {span!r} 不合法")
        if item.text[span["start"] : span["end"]] != span.get("surface"):  # type: ignore[index]
            raise EvalError(f"预测 {item.id} 的 surface 与原文切片不一致：{span!r}")
        spans.append((span["start"], span["end"]))  # type: ignore[index]
    return tuple(sorted(set(spans)))


def _optional(row: dict[str, object], key: str) -> str | None:
    value = row.get(key)
    return value if isinstance(value, str) else None


def load_predictions(path: Path, items: list[SegmentItem]) -> dict[str, Prediction]:
    by_id = {item.id: item for item in items}
    predictions: dict[str, Prediction] = {}
    for row in _read_jsonl(path, "预测文件"):
        item_id = row.get("id")
        if not isinstance(item_id, str) or item_id not in by_id:
            raise EvalError(f"预测文件里的 id {item_id!r} 不在标注集里")
        if item_id in predictions:
            raise EvalError(f"预测文件里的 id {item_id!r} 重复")
        predictions[item_id] = Prediction(
            spans=_pred_spans(row, by_id[item_id]),
            model_id=_optional(row, "model_id"),
            prompt_version=_optional(row, "prompt_version"),
            error=_optional(row, "error"),
        )
    missing = [item.id for item in items if item.id not in predictions]
    if missing:
        raise EvalError(f"预测文件缺少这些段落：{missing}")
    return predictions


def score(
    items: list[SegmentItem], predictions: dict[str, Prediction], benchmark: Path = Path()
) -> ExtractResult:
    scores: list[ItemScore] = []
    tp = fp = fn = relaxed_pred = relaxed_gold = 0
    for item in items:
        pred = predictions[item.id]
        gold, got = set(item.gold), set(pred.spans)
        entry = ItemScore(item, pred, sorted(got - gold), sorted(gold - got))
        tp += len(gold & got)
        fp += len(entry.false_positives)
        fn += len(entry.false_negatives)
        relaxed_pred += sum(any(_overlaps(p, g) for g in gold) for p in got)
        relaxed_gold += sum(any(_overlaps(g, p) for p in got) for g in gold)
        scores.append(entry)
    return ExtractResult(
        benchmark=benchmark,
        items=tuple(scores),
        tp=tp,
        fp=fp,
        fn=fn,
        relaxed_tp_pred=relaxed_pred,
        relaxed_tp_gold=relaxed_gold,
    )


def _context(text: str, span: Span, width: int = 30) -> str:
    start, end = span
    left = text[max(0, start - width) : start].replace("\n", " ")
    right = text[end : end + width].replace("\n", " ")
    return f"…{left}【{text[start:end]}】{right}…".replace("|", "\\|")


def _failure_rows(result: ExtractResult) -> list[str]:
    rows = []
    for entry in result.items:
        text = entry.item.text
        if entry.prediction.error:
            rows.append(f"| {entry.item.id} | 调用失败 | {entry.prediction.error} |")
        for span in entry.false_positives:
            rows.append(f"| {entry.item.id} | 多抽（FP） | {_context(text, span)} |")
        for span in entry.false_negatives:
            rows.append(f"| {entry.item.id} | 漏抽（FN） | {_context(text, span)} |")
    return rows


def render_extract_report(result: ExtractResult) -> str:
    models = sorted({e.prediction.model_id for e in result.items if e.prediction.model_id})
    versions = sorted(
        {e.prediction.prompt_version for e in result.items if e.prediction.prompt_version}
    )
    verdict = "达标" if result.passed else "未达标"
    lines = [
        "# 术语抽取评测报告（extract）",
        "",
        f"- 标注集：`{result.benchmark.as_posix()}`，{len(result.items)} 段，"
        f"金标准 {result.tp + result.fn} 处",
        f"- 模型：{', '.join(models) or '—'}；提示词：{', '.join(versions) or '—'}",
        f"- 门槛：精确匹配 F1 ≥ {F1_BAR:.2f}（{verdict}）",
        "",
        "| 指标 | P | R | F1 |",
        "|---|---|---|---|",
        f"| 精确匹配（主指标） | {result.precision:.4f} | {result.recall:.4f} | {result.f1:.4f} |",
        f"| 有重叠就算（参考） | {result.relaxed_precision:.4f} | "
        f"{result.relaxed_recall:.4f} | {result.relaxed_f1:.4f} |",
        "",
        f"TP {result.tp}，FP {result.fp}，FN {result.fn}。",
        "",
        "## 逐条失败项",
        "",
    ]
    failures = _failure_rows(result)
    if failures:
        lines += ["| 段落 | 类型 | 位置（【】内为该处文本） |", "|---|---|---|", *failures]
    else:
        lines.append("无。")
    return "\n".join(lines) + "\n"
