"""契约：POST /v1/translate 的 NDJSON 流（backend-api.md 第 0、3 节）。"""

import copy
import json
from collections.abc import Callable
from typing import Any

import pytest

from app.contract.common import CourseContext, SuspectKind
from app.contract.translate import TermUsage
from app.llm.errors import LlmError, LlmErrorCode
from app.services.types import Flag, SegmentTranslation, TranslateInput
from tests.contract.helpers import AUTH, load_json, load_ndjson, make_client

URL = "/v1/translate"
X = "\U0001d465"


def _request() -> dict[str, Any]:
    return copy.deepcopy(load_json("translate/request.json"))


def _lines(text: str) -> list[Any]:
    assert text.endswith("\n")
    return [json.loads(line) for line in text.split("\n")[:-1]]


class RecordingTranslator:
    """记录收到的输入；按段落 ID 抛出指定错误，其余段落返回固定结果。"""

    def __init__(
        self,
        *,
        fail: dict[str, LlmErrorCode] | None = None,
        result: SegmentTranslation | None = None,
    ) -> None:
        self.fail = fail or {}
        self.result = result
        self.inputs: list[TranslateInput] = []

    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation:
        self.inputs.append(segment)
        if segment.id in self.fail:
            raise LlmError(self.fail[segment.id], "failed", retry_after=5)
        return self.result or SegmentTranslation(
            text="译文",
            term_usage=(),
            flags=(),
            confidence=0.8,
            model_id="fake",
            prompt_version="translate.fake",
            input_tokens=10,
            output_tokens=3,
            cached=segment.id == "a1b2c3d4e5f60718",
        )


def test_mock_stream_equals_the_golden_fixture(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=_request(), headers=AUTH)

    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/x-ndjson")
    assert _lines(response.text) == load_ndjson("translate/stream.ndjson")


def test_unauthorized_before_streaming(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=_request())

    assert response.status_code == 401
    assert response.json() == load_json("errors/unauthorized.json")


def _set(path: tuple[str | int, ...], value: object) -> dict[str, Any]:
    body = _request()
    target: Any = body
    for key in path[:-1]:
        target = target[key]
    target[path[-1]] = value
    return body


def _too_many() -> dict[str, Any]:
    body = _request()
    body["segments"] = [dict(body["segments"][2], id=f"s{i}") for i in range(21)]
    return body


SECOND_KEY = ("segments", 1, "bindings", 1)
BAD_BODIES = [
    ("21 个段落", _too_many),
    ("target_lang 不支持", lambda: _set(("target_lang",), "en")),
    ("结束位置超出 UTF-16 长度", lambda: _set((*SECOND_KEY, "end"), 86)),
    ("起点落在代理对中间", lambda: _set((*SECOND_KEY, "start"), 15)),
    ("起点不小于终点", lambda: _set((*SECOND_KEY, "start"), 42)),
    ("负偏移", lambda: _set((*SECOND_KEY, "start"), -1)),
    ("confidence 超出 0..1", lambda: _set((*SECOND_KEY, "confidence"), 1.5)),
    ("未知 authority", lambda: _set((*SECOND_KEY, "authority"), "GUESS")),
    ("缺少 bindings", lambda: _set(("segments", 2), {"id": "x", "text": "t", "role": "BODY"})),
]


@pytest.mark.parametrize("make_body", [m for _, m in BAD_BODIES], ids=[n for n, _ in BAD_BODIES])
def test_invalid_requests_are_bad_request(
    monkeypatch: pytest.MonkeyPatch, make_body: Callable[[], dict[str, Any]]
) -> None:
    client = make_client(monkeypatch)

    response = client.post(URL, json=make_body(), headers=AUTH)

    assert response.status_code == 400
    assert response.json() == load_json("errors/bad-request.json")


def test_twenty_segments_are_allowed(monkeypatch: pytest.MonkeyPatch) -> None:
    body = _request()
    body["segments"] = [dict(body["segments"][0], id=f"s{i}") for i in range(20)]
    client = make_client(monkeypatch)

    response = client.post(URL, json=body, headers=AUTH)

    assert response.status_code == 200
    assert len(_lines(response.text)) == 21


def test_translator_receives_codepoint_offsets(monkeypatch: pytest.MonkeyPatch) -> None:
    translator = RecordingTranslator()
    client = make_client(monkeypatch, translator=translator)

    client.post(URL, json=_request(), headers=AUTH)

    key = translator.inputs[1].bindings[1]
    assert (key.start, key.end) == (38, 41)  # 线上是 39..42：前面有一个 𝑥
    text = translator.inputs[1].text
    assert text[key.start : key.end] == "key"


def test_failed_segment_becomes_segment_error_and_others_continue(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    translator = RecordingTranslator(fail={"0f1e2d3c4b5a6978": LlmErrorCode.RATE_LIMITED})
    client = make_client(monkeypatch, translator=translator)

    lines = _lines(client.post(URL, json=_request(), headers=AUTH).text)

    assert [line["type"] for line in lines] == ["segment", "segment_error", "segment", "done"]
    assert lines[1] == {
        "type": "segment_error",
        "segment_id": "0f1e2d3c4b5a6978",
        "code": "RATE_LIMITED",
    }
    assert lines[-1] == {
        "type": "done",
        "usage": {"input_tokens": 20, "output_tokens": 6},
        "cached_segments": 1,
    }


def test_flag_offsets_are_converted_to_utf16(monkeypatch: pytest.MonkeyPatch) -> None:
    flag = Flag(
        kind=SuspectKind.TERM_MISMATCH,
        source_start=38,
        source_end=41,
        target_start=2,
        target_end=3,
        detail="d",
        alternatives=("键",),
    )
    result = SegmentTranslation(
        text=f"{X} 键",
        term_usage=(TermUsage(term_id="t", source="key", used_translation="键", matched=False),),
        flags=(flag,),
        confidence=0.5,
        model_id="fake",
        prompt_version="translate.fake",
    )
    body = _request()
    body["segments"] = [body["segments"][1]]
    client = make_client(monkeypatch, translator=RecordingTranslator(result=result))

    line = _lines(client.post(URL, json=body, headers=AUTH).text)[0]

    assert line["flags"] == [
        {
            "kind": "TERM_MISMATCH",
            "source_start": 39,
            "source_end": 42,
            "target_start": 3,
            "target_end": 4,
            "detail": "d",
            "alternatives": ["键"],
        }
    ]
