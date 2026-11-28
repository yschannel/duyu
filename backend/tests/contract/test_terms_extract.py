"""契约：POST /v1/terms/extract 的 mock、鉴权与错误响应（backend-api.md 第 0、2 节）。"""

import copy
from collections.abc import Callable, Sequence
from typing import Any

import pytest

from app.contract.common import CourseContext
from app.llm.errors import LlmError, LlmErrorCode
from app.services.types import Extraction, SourceSegment
from tests.contract.helpers import AUTH, load_json, make_client

URL = "/v1/terms/extract"
MARKER = "SOURCE_MARKER_9c2f"


def _request() -> dict[str, Any]:
    return copy.deepcopy(load_json("terms-extract/request.json"))


def _with_texts(*texts: str) -> dict[str, Any]:
    body = _request()
    body["segments"] = [
        {"id": f"s{i:015d}", "text": text, "role": "BODY"} for i, text in enumerate(texts)
    ]
    return body


class RaisingExtractor:
    def __init__(self, error: LlmError) -> None:
        self.error = error

    async def extract(self, course: CourseContext, segments: Sequence[SourceSegment]) -> Extraction:
        raise self.error


def test_mock_response_equals_the_golden_fixture(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=load_json("terms-extract/request.json"), headers=AUTH)

    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/json")
    assert response.json() == load_json("terms-extract/response.json")


def test_mock_matches_whole_words_case_insensitively(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)
    body = _with_texts("Binary Heap first; binary heaps and keyboard do not count.")

    terms = client.post(URL, json=body, headers=AUTH).json()["terms"]

    assert [t["lemma"] for t in terms] == ["binary heap"]
    assert terms[0]["occurrences"] == [
        {"segment_id": "s000000000000000", "start": 0, "end": 11, "surface": "Binary Heap"}
    ]


def test_text_without_known_terms_yields_no_terms(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=_with_texts("Nothing to see here."), headers=AUTH)

    assert response.json()["terms"] == []


def test_offsets_after_supplementary_characters_are_utf16(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)
    body = _with_texts("\U0001d465\U0001d465 key")

    occ = client.post(URL, json=body, headers=AUTH).json()["terms"][0]["occurrences"][0]

    assert (occ["start"], occ["end"]) == (5, 8)


@pytest.mark.parametrize(
    "headers",
    [{}, {"X-Duyu-Token": "wrong"}, {"X-Duyu-Token": ""}],
    ids=["缺少令牌", "令牌错误", "空令牌"],
)
def test_bad_token_is_unauthorized(
    monkeypatch: pytest.MonkeyPatch, headers: dict[str, str]
) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=_request(), headers=headers)

    assert response.status_code == 401
    assert response.json() == load_json("errors/unauthorized.json")


def test_no_configured_tokens_rejects_everyone(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch, tokens="")

    response = client.post(URL, json=_request(), headers={"X-Duyu-Token": ""})

    assert response.status_code == 401


def test_any_configured_token_is_accepted(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch, tokens="alpha, beta")

    response = client.post(URL, json=_request(), headers={"X-Duyu-Token": "beta"})

    assert response.status_code == 200


def test_token_is_checked_before_the_body(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json={"nonsense": True})

    assert response.status_code == 401


def _too_many() -> dict[str, Any]:
    return _with_texts(*["x"] * 41)


def _extra_field() -> dict[str, Any]:
    body = _request()
    body["segments"][0]["extra"] = 1
    return body


def _bad_role() -> dict[str, Any]:
    body = _request()
    body["segments"][0]["role"] = "PARAGRAPH"
    return body


def _bad_subject() -> dict[str, Any]:
    body = _request()
    body["course"]["subject"] = "MATH"
    return body


BAD_BODIES = [
    ("41 个段落", _too_many),
    ("0 个段落", lambda: _with_texts()),
    ("未知字段", _extra_field),
    ("未知 role", _bad_role),
    ("未知 subject", _bad_subject),
]


@pytest.mark.parametrize("make_body", [m for _, m in BAD_BODIES], ids=[n for n, _ in BAD_BODIES])
def test_invalid_requests_are_bad_request(
    monkeypatch: pytest.MonkeyPatch, make_body: Callable[[], dict[str, Any]]
) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=make_body(), headers=AUTH)

    assert response.status_code == 400
    assert response.json() == load_json("errors/bad-request.json")


def test_forty_segments_are_allowed(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=_with_texts(*["x"] * 40), headers=AUTH)

    assert response.status_code == 200


def test_malformed_json_is_bad_request(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)
    headers = {**AUTH, "content-type": "application/json"}

    response = client.post(URL, content=f'{{"segments": "{MARKER}', headers=headers)

    assert response.status_code == 400
    assert MARKER not in response.text


def test_bad_request_does_not_echo_the_input(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)
    body = _with_texts(MARKER)
    body["segments"][0]["role"] = MARKER

    response = client.post(URL, json=body, headers=AUTH)

    assert response.status_code == 400
    assert MARKER not in response.text


LLM_ERRORS = [
    (LlmErrorCode.BAD_REQUEST, 400, "errors/bad-request.json"),
    (LlmErrorCode.RATE_LIMITED, 429, "errors/rate-limited.json"),
    (LlmErrorCode.CONTENT_BLOCKED, 422, "errors/content-blocked.json"),
    (LlmErrorCode.UPSTREAM_UNAVAILABLE, 503, "errors/upstream-unavailable.json"),
]


@pytest.mark.parametrize(
    ("code", "status", "fixture"), LLM_ERRORS, ids=[c for c, _, _ in LLM_ERRORS]
)
def test_gateway_errors_map_to_the_contract(
    monkeypatch: pytest.MonkeyPatch, code: LlmErrorCode, status: int, fixture: str
) -> None:
    extractor = RaisingExtractor(LlmError(code, f"upstream said {MARKER}"))
    client = make_client(monkeypatch, term_extractor=extractor)

    response = client.post(URL, json=_request(), headers=AUTH)

    assert response.status_code == status
    assert response.json() == load_json(fixture)
    assert MARKER not in response.text


@pytest.mark.parametrize(
    ("retry_after", "header"),
    [(2.2, "3"), (3.0, "3"), (0.0, "0"), (86400.0, "86400")],
)
def test_rate_limit_passes_retry_after_rounded_up(
    monkeypatch: pytest.MonkeyPatch, retry_after: float, header: str
) -> None:
    error = LlmError(LlmErrorCode.RATE_LIMITED, "limited", retry_after=retry_after)
    client = make_client(monkeypatch, term_extractor=RaisingExtractor(error))

    response = client.post(URL, json=_request(), headers=AUTH)

    assert response.status_code == 429
    assert response.headers["retry-after"] == header


def test_rate_limit_without_retry_after_sends_no_header(monkeypatch: pytest.MonkeyPatch) -> None:
    error = LlmError(LlmErrorCode.RATE_LIMITED, "limited")
    client = make_client(monkeypatch, term_extractor=RaisingExtractor(error))

    response = client.post(URL, json=_request(), headers=AUTH)

    assert response.status_code == 429
    assert "retry-after" not in response.headers
