"""真实抽取实现经 HTTP 边界：偏移是 UTF-16 码元（含补充平面字符的段落）。"""

import pytest

from app.terms.extractor import LlmTermExtractor
from app.terms.seed import load_default_seed_lexicon
from app.translate.prompt import load_template
from tests.contract.helpers import AUTH, make_client, utf16_slice
from tests.llm.fakes import FakeProvider, make_gateway
from tests.terms.helpers import answer, completion, model_term

SEGMENT_ID = "a1b2c3d4e5f60718"


def test_offsets_are_utf16_after_supplementary_characters(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    text = "Let 𝑥 be the key of a node in a binary heap; a splay tree differs."
    extractor = LlmTermExtractor(
        make_gateway(
            FakeProvider([completion(answer(model_term("splay tree", segment_id=SEGMENT_ID)))])
        ),
        lexicon=load_default_seed_lexicon(),
        model_id="deepseek-flash",
        template=load_template("extract.v1"),
    )
    client = make_client(monkeypatch, term_extractor=extractor)
    body = {
        "course": {
            "course_name": "数据结构",
            "subject": "CS",
            "textbook": "Open Data Structures",
            "syllabus_keywords": [],
        },
        "segments": [{"id": SEGMENT_ID, "text": text, "role": "BODY"}],
    }
    response = client.post("/v1/terms/extract", json=body, headers=AUTH)
    assert response.status_code == 200, response.text
    data = response.json()
    found = {
        (o["surface"], utf16_slice(text, o["start"], o["end"]))
        for term in data["terms"]
        for o in term["occurrences"]
    }
    assert all(surface == sliced for surface, sliced in found)
    lemmas = {term["lemma"]: term["senses"][0]["authority"] for term in data["terms"]}
    assert lemmas["binary heap"] == "STANDARD"
    assert lemmas["key"] == "STANDARD"
    assert lemmas["splay tree"] == "MODEL"
    assert data["prompt_version"] == "extract.v1"
    key = next(t for t in data["terms"] if t["lemma"] == "key")["occurrences"][0]
    assert (key["start"], key["end"]) == (14, 17), "𝑥 占 2 个码元"
