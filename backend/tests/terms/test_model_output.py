"""解析 extract.v1 的模型回答：不合格式时返回 None，不抛出。"""

import json

import pytest

from app.terms.model_output import parse_model_terms
from tests.terms.helpers import answer, model_term


def test_parses_a_valid_answer() -> None:
    raw = answer(model_term("amortized analysis", senses=[("摊还分析", "平摊代价")]))
    terms = parse_model_terms(raw)
    assert terms is not None and len(terms) == 1
    term = terms[0]
    assert (term.segment_id, term.surface, term.lemma) == (
        "s1",
        "amortized analysis",
        "amortized analysis",
    )
    assert [(s.translation, s.gloss) for s in term.senses] == [("摊还分析", "平摊代价")]
    assert (term.chosen, term.confidence) == (0, 0.8)


def test_accepts_fenced_json_and_empty_list() -> None:
    assert parse_model_terms('```json\n{"terms": []}\n```') == ()


def _broken(**changes: object) -> str:
    term = model_term("splay tree")
    term.update(changes)
    return json.dumps({"terms": [term]}, ensure_ascii=False)


@pytest.mark.parametrize(
    "raw",
    [
        "not json",
        "[]",
        '{"items": []}',
        '{"terms": {}}',
        '{"terms": ["x"]}',
        _broken(surface=""),
        _broken(surface=1),
        _broken(lemma=None),
        _broken(segment_id=""),
        _broken(senses=[]),
        _broken(senses=[{"translation": "", "gloss": "g"}]),
        _broken(senses=[{"translation": "伸展树"}]),
        _broken(chosen=1),
        _broken(chosen=True),
        _broken(chosen=-1),
        _broken(confidence=1.5),
        _broken(confidence=-0.1),
        _broken(confidence=True),
        _broken(confidence="0.8"),
        '{"terms": [{"segment_id": "s1", "surface": "\ud835", "lemma": "x", '
        '"senses": [{"translation": "t", "gloss": "g"}], "chosen": 0, "confidence": 0.5}]}',
    ],
)
def test_rejects_malformed_answers(raw: str) -> None:
    assert parse_model_terms(raw) is None


def test_integer_confidence_is_accepted() -> None:
    terms = parse_model_terms(_broken(confidence=1))
    assert terms is not None and terms[0].confidence == 1.0
