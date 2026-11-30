"""术语基准集的读取、判对规则和假模型。格式说明见 eval/README.md。"""

from __future__ import annotations

import json
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path
from typing import Protocol


class EvalError(Exception):
    """用法或数据错误，对应退出码 2。"""


@dataclass(frozen=True)
class TermItem:
    id: str
    term: str
    context: str
    accepted: list[str]
    course: str = ""
    tags: list[str] = field(default_factory=list)


def read_text(path: Path, what: str) -> str:
    if not path.is_file():
        raise EvalError(f"找不到{what}文件：{path}")
    try:
        return path.read_text(encoding="utf-8")
    except UnicodeDecodeError as exc:
        raise EvalError(f"{path}: 不是 UTF-8 编码（第 {exc.start} 字节）") from exc
    except OSError as exc:
        raise EvalError(f"读取 {path} 失败：{exc.strerror or exc}") from exc


def parse_json(text: str, where: str) -> object:
    """JSON 语法错误和数值错误（如超过 4300 位的整数）都算数据错误。"""
    try:
        return json.loads(text)
    except json.JSONDecodeError as exc:
        raise EvalError(f"{where}: 不是合法的 JSON（{exc.msg}）") from exc
    except ValueError as exc:
        raise EvalError(f"{where}: JSON 里的数值无法解析（{exc}）") from exc


def read_json_lines(path: Path, what: str) -> list[tuple[str, object]]:
    """逐行解析 JSONL，跳过空行；返回 (位置, 对象)。"""
    rows: list[tuple[str, object]] = []
    lines = read_text(path, what).splitlines()
    for lineno, line in enumerate(lines, start=1):
        if line.strip():
            where = f"{path}:{lineno}"
            rows.append((where, parse_json(line, where)))
    return rows


def _require_str(obj: dict, key: str, where: str) -> str:
    value = obj.get(key)
    if not isinstance(value, str) or not value.strip():
        raise EvalError(f"{where}: 字段 {key!r} 必须是非空字符串")
    return value


def _str_list(obj: dict, key: str, where: str, *, non_empty: bool) -> list[str]:
    value = obj.get(key, [])
    ok = isinstance(value, list) and all(isinstance(v, str) for v in value)
    if non_empty:
        ok = ok and bool(value) and all(v.strip() for v in value)
    if not ok:
        kind = "非空的字符串列表" if non_empty else "字符串列表"
        raise EvalError(f"{where}: 字段 {key!r} 必须是{kind}")
    return value


def _parse_item(obj: object, where: str) -> TermItem:
    if not isinstance(obj, dict):
        raise EvalError(f"{where}: 每行必须是一个 JSON 对象")
    item_id = _require_str(obj, "id", where)
    where = f"{where} ({item_id})"
    course = obj.get("course", "")
    if not isinstance(course, str):
        raise EvalError(f"{where}: 字段 'course' 必须是字符串")
    return TermItem(
        id=item_id,
        term=_require_str(obj, "term", where),
        context=_require_str(obj, "context", where),
        accepted=_str_list(obj, "accepted", where, non_empty=True),
        course=course,
        tags=_str_list(obj, "tags", where, non_empty=False),
    )


def load_terms(path: Path) -> list[TermItem]:
    items: list[TermItem] = []
    seen: set[str] = set()
    for where, obj in read_json_lines(path, "基准集"):
        item = _parse_item(obj, where)
        if item.id in seen:
            raise EvalError(f"{where} ({item.id}): id 重复")
        seen.add(item.id)
        items.append(item)
    if not items:
        raise EvalError(f"基准集为空：{path}")
    return items


# ---------- 判对 ----------


def normalize(text: str) -> str:
    """NFKC（全角转半角）→ 合并空白 → 忽略英文大小写。"""
    text = unicodedata.normalize("NFKC", text)
    return " ".join(text.split()).casefold()


def is_correct(output: str, accepted: list[str]) -> bool:
    got = normalize(output)
    return bool(got) and any(got == normalize(a) for a in accepted)


# ---------- 模型 ----------


class TermModel(Protocol):
    model_id: str
    prompt_version: str

    def translate_term(self, item: TermItem) -> str: ...


def _provenance(obj: dict, where: str) -> tuple[str, str]:
    model_id, prompt_version = obj.get("model_id"), obj.get("prompt_version")
    if (
        not isinstance(model_id, str)
        or not isinstance(prompt_version, str)
        or not model_id.strip()
        or not prompt_version.strip()
    ):
        raise EvalError(f"{where}: 'model_id' 和 'prompt_version' 要同时给出，且都是非空字符串")
    return model_id, prompt_version


class FakeModel:
    """从预测文件读答案的假模型，用来测试评测流程本身。

    预测文件每行：{"id": "...", "output": "..."}；缺失的 id 视为空输出（判错）。
    """

    prompt_version = "—"

    def __init__(self, predictions: Path) -> None:
        self.model_id = f"fake:{predictions.name}"
        self._answers: dict[str, str] = {}
        provenance: set[tuple[str, str]] = set()
        unattributed: list[str] = []  # 既没有来源、也不是失败记录的行
        for where, obj in read_json_lines(predictions, "预测"):
            if (
                not isinstance(obj, dict)
                or not isinstance(obj.get("id"), str)
                or not isinstance(obj.get("output"), str)
            ):
                raise EvalError(f"{where}: 需要字符串字段 'id' 和 'output'")
            if obj["id"] in self._answers:
                raise EvalError(f"{where}: id 重复：{obj['id']}（同一条不能有两个答案）")
            self._answers[obj["id"]] = obj["output"]
            if "error" in obj:
                # 失败记录只能是空答案（按判错计），不能借 error 带进一个不知来源的答案
                if not isinstance(obj["error"], str) or obj["output"] != "":
                    raise EvalError(f"{where}: 失败记录的 'error' 要是字符串，'output' 必须为空")
            elif "model_id" in obj or "prompt_version" in obj:
                provenance.add(_provenance(obj, where))
            else:
                unattributed.append(where)
        if provenance and unattributed:
            raise EvalError(
                f"{unattributed[0]}: 预测文件带模型来源，但这一行既没有来源也不是失败记录"
            )
        self._apply_provenance(provenance, predictions)

    def _apply_provenance(self, provenance: set[tuple[str, str]], predictions: Path) -> None:
        """真实适配器（evallib/predict.py）写的预测带上游实际返回的模型和提示词版本；
        同一文件只能来自一个模型、一个提示词版本，报告和基线照实记录。"""
        if not provenance:
            return
        if len(provenance) > 1:
            raise EvalError(f"预测文件混有多个模型或提示词版本：{sorted(provenance)}")
        ((model_id, prompt_version),) = provenance
        self.model_id = f"{model_id}（预测文件 {predictions.name}）"
        self.prompt_version = prompt_version

    def translate_term(self, item: TermItem) -> str:
        return self._answers.get(item.id, "")
