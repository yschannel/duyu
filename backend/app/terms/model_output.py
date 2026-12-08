"""解析 extract.v1 的模型回答（格式见 `backend/prompts/extract.v1.md`）：

`{"terms": [{"segment_id", "surface", "lemma", "senses": [{"translation", "gloss"}],
"chosen", "confidence"}]}`

任何一处不合约定格式都返回 None（由调用方决定是否修复），不抛出、不记录回答内容。
这里只管格式；surface 在不在原文里、是不是公式，由 `app/terms/resolve.py` 判断。
"""

import json
from dataclasses import dataclass

_SURROGATES = range(0xD800, 0xE000)
_FENCE = "```"


@dataclass(frozen=True)
class ModelSense:
    translation: str
    gloss: str


@dataclass(frozen=True)
class ModelTerm:
    segment_id: str
    surface: str
    lemma: str
    senses: tuple[ModelSense, ...]
    chosen: int
    confidence: float


def _text(value: object, *, allow_empty: bool = False) -> str | None:
    if not isinstance(value, str) or any(ord(ch) in _SURROGATES for ch in value):
        return None
    value = value.strip()
    return value if value or allow_empty else None


def _strip_fence(raw: str) -> str:
    text = raw.strip()
    if text.startswith(_FENCE) and text.endswith(_FENCE) and len(text) > 2 * len(_FENCE):
        body = text[len(_FENCE) : -len(_FENCE)]
        return body.split("\n", 1)[1] if "\n" in body else body
    return text


def _sense(item: object) -> ModelSense | None:
    if not isinstance(item, dict):
        return None
    translation = _text(item.get("translation"))
    gloss = _text(item.get("gloss"), allow_empty=True)
    if translation is None or gloss is None:
        return None
    return ModelSense(translation, gloss)


def _senses(value: object) -> tuple[ModelSense, ...] | None:
    if not isinstance(value, list) or not value:
        return None
    senses = tuple(_sense(item) for item in value)
    return None if any(s is None for s in senses) else senses  # type: ignore[return-value]


def _number(value: object) -> float | None:
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    return float(value) if 0.0 <= value <= 1.0 else None


def _term(item: object) -> ModelTerm | None:
    if not isinstance(item, dict):
        return None
    segment_id = _text(item.get("segment_id"))
    surface = _text(item.get("surface"))
    lemma = _text(item.get("lemma"))
    senses = _senses(item.get("senses"))
    chosen = item.get("chosen")
    confidence = _number(item.get("confidence"))
    if segment_id is None or surface is None or lemma is None or senses is None:
        return None
    if isinstance(chosen, bool) or not isinstance(chosen, int) or not 0 <= chosen < len(senses):
        return None
    if confidence is None:
        return None
    return ModelTerm(segment_id, surface, lemma, senses, chosen, confidence)


def parse_model_terms(raw: str) -> tuple[ModelTerm, ...] | None:
    try:
        obj = json.loads(_strip_fence(raw))
    except ValueError:
        return None
    if not isinstance(obj, dict) or not isinstance(obj.get("terms"), list):
        return None
    terms = tuple(_term(item) for item in obj["terms"])
    return None if any(t is None for t in terms) else terms  # type: ignore[return-value]
