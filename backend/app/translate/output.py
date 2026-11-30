"""解析模型的 JSON 回答：`{"translation": "...", "terms": [{"n": 1, "used_translation": "..."}]}`。

不合约定格式时返回 None（由调用方决定是否修复），不抛出、不记录回答内容。
"""

import json
from dataclasses import dataclass

_SURROGATES = range(0xD800, 0xE000)
_FENCE = "```"


@dataclass(frozen=True)
class ModelAnswer:
    translation: str
    used: dict[int, str]  # n → 模型声明的译法（已去掉首尾空白）


def _clean(value: object) -> str | None:
    if not isinstance(value, str) or any(ord(ch) in _SURROGATES for ch in value):
        return None
    return value.strip()


def _strip_fence(raw: str) -> str:
    text = raw.strip()
    if text.startswith(_FENCE) and text.endswith(_FENCE) and len(text) > 2 * len(_FENCE):
        body = text[len(_FENCE) : -len(_FENCE)]
        return body.split("\n", 1)[1] if "\n" in body else body
    return text


def _used(terms: object) -> dict[int, str] | None:
    if not isinstance(terms, list):
        return None
    used: dict[int, str] = {}
    for item in terms:
        if not isinstance(item, dict):
            return None
        n = item.get("n")
        value = _clean(item.get("used_translation"))
        if isinstance(n, bool) or not isinstance(n, int) or value is None:
            return None
        used[n] = value
    return used


def parse_answer(raw: str) -> ModelAnswer | None:
    try:
        obj = json.loads(_strip_fence(raw))
    except ValueError:
        return None
    if not isinstance(obj, dict):
        return None
    translation = _clean(obj.get("translation"))
    used = _used(obj.get("terms", []))
    if not translation or used is None:
        return None
    return ModelAnswer(translation=translation, used=used)
