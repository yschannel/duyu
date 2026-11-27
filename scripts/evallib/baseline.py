"""基线的读、写和逐条比较。

逐条基线同时记录 passed_ids 和 failed_ids：只记 failed_ids 的话，
基准集新加的条目会被误当成"基线通过"，一答错就冒充新增失败。
旧格式（只有 accuracy_pct）仍能读，只是不能逐条比较。
"""

from __future__ import annotations

import json
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path

from evallib.terms import EvalError

ID_LISTS = ("passed_ids", "failed_ids")


@dataclass(frozen=True)
class Baseline:
    accuracy_pct: float
    passed_ids: frozenset[str] | None
    failed_ids: frozenset[str] | None

    @property
    def per_item(self) -> bool:
        return self.passed_ids is not None


@dataclass(frozen=True)
class Diff:
    new_failures: frozenset[str]  # 本次失败、基线通过
    fixed: frozenset[str]  # 本次通过、基线失败
    not_in_baseline: frozenset[str]  # 基线里没有记录


def _accuracy(obj: dict, path: Path) -> float:
    value = obj.get("accuracy_pct")
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not 0 <= value <= 100:
        raise EvalError(f"{path}: 'accuracy_pct' 必须是 0–100 之间的数")
    return float(value)


def _id_set(obj: dict, key: str, path: Path) -> frozenset[str]:
    value = obj[key]
    if not isinstance(value, list) or not all(isinstance(v, str) and v.strip() for v in value):
        raise EvalError(f"{path}: {key!r} 必须是非空字符串组成的列表")
    dupes = sorted({v for v in value if value.count(v) > 1})
    if dupes:
        raise EvalError(f"{path}: {key!r} 中 id 重复：{', '.join(dupes)}")
    return frozenset(value)


def load_baseline(path: Path, suite: str) -> Baseline:
    if not path.is_file():
        raise EvalError(f"找不到基线文件：{path}")
    try:
        obj = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise EvalError(f"{path}: 不是合法的 JSON（{exc.msg}）") from exc
    if not isinstance(obj, dict) or obj.get("suite") != suite:
        raise EvalError(f"{path}: 基线的 suite 必须是 {suite!r}")
    accuracy = _accuracy(obj, path)
    present = [key for key in ID_LISTS if key in obj]
    if not present:
        return Baseline(accuracy, None, None)
    if len(present) == 1:
        raise EvalError(f"{path}: 'passed_ids' 和 'failed_ids' 必须同时给出")
    passed = _id_set(obj, "passed_ids", path)
    failed = _id_set(obj, "failed_ids", path)
    both = sorted(passed & failed)
    if both:
        raise EvalError(f"{path}: 这些 id 同时出现在两个列表中：{', '.join(both)}")
    return Baseline(accuracy, passed, failed)


def compare(baseline: Baseline, passed: Iterable[str], failed: Iterable[str]) -> Diff | None:
    """与逐条基线比较；旧格式基线返回 None。"""
    if baseline.passed_ids is None or baseline.failed_ids is None:
        return None
    passed, failed = frozenset(passed), frozenset(failed)
    known = baseline.passed_ids | baseline.failed_ids
    return Diff(
        new_failures=failed & baseline.passed_ids,
        fixed=passed & baseline.failed_ids,
        not_in_baseline=(passed | failed) - known,
    )


def write_baseline(path: Path, record: dict) -> None:
    """record 由 report.baseline_record 生成；不含任何标准译法。"""
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(record, ensure_ascii=False, indent=2) + "\n"
    path.write_text(text, encoding="utf-8")
