"""黄金样例能被契约模型解析，且样例自身的偏移按 UTF-16 码元自洽（backend-api.md 第 0 节）。"""

from typing import Any

import pytest

from app.contract.common import ErrorResponse
from app.contract.extract import ExtractRequest, ExtractResponse
from app.contract.translate import TranslateRequest, stream_line_adapter
from tests.contract.helpers import FIXTURES, load_json, load_ndjson, utf16_len, utf16_slice

ERROR_FIXTURES = {
    "errors/bad-request.json": "BAD_REQUEST",
    "errors/unauthorized.json": "UNAUTHORIZED",
    "errors/rate-limited.json": "RATE_LIMITED",
    "errors/content-blocked.json": "CONTENT_BLOCKED",
    "errors/upstream-unavailable.json": "UPSTREAM_UNAVAILABLE",
}
STREAM_FIXTURES = ("translate/stream.ndjson", "translate/stream-with-flags.ndjson")
ALL_FIXTURES = {
    "README.md",
    "terms-extract/request.json",
    "terms-extract/response.json",
    "translate/request.json",
    *STREAM_FIXTURES,
    *ERROR_FIXTURES,
}


def test_every_fixture_file_is_covered_by_a_test() -> None:
    on_disk = {p.relative_to(FIXTURES).as_posix() for p in FIXTURES.rglob("*") if p.is_file()}
    assert on_disk == ALL_FIXTURES


def test_extract_fixtures_parse() -> None:
    ExtractRequest.model_validate(load_json("terms-extract/request.json"))
    ExtractResponse.model_validate(load_json("terms-extract/response.json"))


def test_translate_request_fixture_parses() -> None:
    TranslateRequest.model_validate(load_json("translate/request.json"))


@pytest.mark.parametrize("name", STREAM_FIXTURES)
def test_every_stream_line_parses(name: str) -> None:
    lines = load_ndjson(name)
    for line in lines:
        stream_line_adapter.validate_python(line)
    assert lines[-1]["type"] == "done"
    assert all(line["type"] != "done" for line in lines[:-1])


@pytest.mark.parametrize(("name", "code"), ERROR_FIXTURES.items())
def test_error_fixtures_parse_and_match_their_code(name: str, code: str) -> None:
    parsed = ErrorResponse.model_validate(load_json(name))
    assert parsed.error.code == code


def _texts(request: dict[str, Any]) -> dict[str, str]:
    return {segment["id"]: segment["text"] for segment in request["segments"]}


def test_requests_contain_supplementary_plane_text() -> None:
    for name in ("terms-extract/request.json", "translate/request.json"):
        texts = _texts(load_json(name)).values()
        assert any(utf16_len(text) > len(text) for text in texts), name


def test_extract_occurrences_are_utf16_slices_of_the_request_text() -> None:
    texts = _texts(load_json("terms-extract/request.json"))
    for term in load_json("terms-extract/response.json")["terms"]:
        for occ in term["occurrences"]:
            assert utf16_slice(texts[occ["segment_id"]], occ["start"], occ["end"]) == occ["surface"]


def test_translate_bindings_are_utf16_slices_of_the_request_text() -> None:
    for segment in load_json("translate/request.json")["segments"]:
        for binding in segment["bindings"]:
            sliced = utf16_slice(segment["text"], binding["start"], binding["end"])
            assert sliced == binding["source"]


def test_flag_fixture_offsets_point_into_source_and_translation() -> None:
    sources = _texts(load_json("translate/request.json"))
    for line in load_ndjson("translate/stream-with-flags.ndjson"):
        for flag in line.get("flags", []):
            assert utf16_slice(
                sources[line["segment_id"]], flag["source_start"], flag["source_end"]
            )
            if flag["target_start"] is not None:
                target = utf16_slice(line["text"], flag["target_start"], flag["target_end"])
                assert target in {u["used_translation"] for u in line["term_usage"]}
