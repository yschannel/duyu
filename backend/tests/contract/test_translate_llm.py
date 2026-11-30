"""契约：真实翻译实现（经网关、假供应商）接到 POST /v1/translate 上（backend-api.md 第 3 节）。

- 每一行都符合 `StreamLine`；每段调用一次模型（修复是该段第二次）；
- 某段失败输出 `segment_error`，其余段落继续，最后照常输出 `done`；
- 翻译实现抛出意外异常时同样只影响这一段，日志不带异常消息（可能含原文）。
"""

import copy
import json
import logging
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.contract.common import CourseContext
from app.contract.translate import stream_line_adapter
from app.llm.errors import LlmError, LlmErrorCode
from app.services.types import SegmentTranslation, TranslateInput
from app.translate.llm_translator import LlmTranslator
from app.translate.prompt import load_template
from tests.contract.helpers import AUTH, load_json, make_client
from tests.llm.fakes import FakeProvider, make_gateway
from tests.translate.helpers import UPSTREAM_MODEL, answer, completion

URL = "/v1/translate"
MARKER = "SOURCE_MARKER_91c2"


def _request() -> dict[str, Any]:
    return copy.deepcopy(load_json("translate/request.json"))


def _translator(provider: FakeProvider) -> LlmTranslator:
    return LlmTranslator(
        make_gateway(provider, max_attempts=1),
        model_id="deepseek-flash",
        template=load_template("translate.v1"),
    )


def _post(client: TestClient, body: dict[str, Any]) -> list[Any]:
    response = client.post(URL, json=body, headers=AUTH)
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/x-ndjson")
    raw = [json.loads(line) for line in response.text.splitlines()]
    for line in raw:
        stream_line_adapter.validate_python(line)
    return raw


def test_real_translator_stream(monkeypatch: pytest.MonkeyPatch) -> None:
    provider = FakeProvider(
        [
            completion(answer("二叉堆是一棵完全二叉树。", "二叉堆", "完全二叉树")),
            LlmError(LlmErrorCode.CONTENT_BLOCKED, "blocked"),
            completion(answer("这一段照常翻译。")),
        ]
    )
    client = make_client(monkeypatch, translator=_translator(provider))
    lines = _post(client, _request())
    assert provider.calls == 3
    assert [line["type"] for line in lines] == ["segment", "segment_error", "segment", "done"]
    first = lines[0]
    assert first["segment_id"] == "a1b2c3d4e5f60718"
    assert [u["matched"] for u in first["term_usage"]] == [True, True]
    assert first["flags"] == []
    assert first["model_id"] == UPSTREAM_MODEL
    assert first["prompt_version"] == "translate.v1"
    assert lines[1] == {
        "type": "segment_error",
        "segment_id": "0f1e2d3c4b5a6978",
        "code": "CONTENT_BLOCKED",
    }
    assert lines[3]["usage"] == {"input_tokens": 200, "output_tokens": 40}
    assert lines[3]["cached_segments"] == 0


def test_term_mismatch_flag_offsets_are_utf16(monkeypatch: pytest.MonkeyPatch) -> None:
    """第二段含补充平面字符 𝑥：疑点的原文偏移按 UTF-16 输出，切出来正好是绑定的原文。"""
    body = _request()
    body["segments"] = [body["segments"][1]]
    wrong = answer("对二元堆中每个节点 𝑥，𝑥 的键不大于其子节点的键。", "二元堆", "键")
    provider = FakeProvider([completion(wrong), completion(wrong)])
    lines = _post(make_client(monkeypatch, translator=_translator(provider)), body)
    assert provider.calls == 2
    (flag,) = lines[0]["flags"]
    assert flag["kind"] == "TERM_MISMATCH"
    units = body["segments"][0]["text"].encode("utf-16-le")
    source = units[flag["source_start"] * 2 : flag["source_end"] * 2].decode("utf-16-le")
    assert source == "binary heap"
    target_units = lines[0]["text"].encode("utf-16-le")
    target = target_units[flag["target_start"] * 2 : flag["target_end"] * 2].decode("utf-16-le")
    assert target == "二元堆"
    assert flag["alternatives"] == ["二叉堆"]


class ExplodingTranslator:
    """第二段抛出带原文的意外异常（不是 LlmError），其余段落正常。"""

    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation:
        if segment.id == "0f1e2d3c4b5a6978":
            raise RuntimeError(f"unexpected failure near {MARKER}")
        return SegmentTranslation(
            text="译文",
            term_usage=(),
            flags=(),
            confidence=1.0,
            model_id="fake",
            prompt_version="translate.fake",
        )


def test_unexpected_exception_is_segment_error(
    monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    client = make_client(monkeypatch, translator=ExplodingTranslator())
    with caplog.at_level(logging.DEBUG):
        lines = _post(client, _request())
    assert [line["type"] for line in lines] == ["segment", "segment_error", "segment", "done"]
    assert lines[1]["code"] == "UPSTREAM_UNAVAILABLE"
    logged = "\n".join(
        r.getMessage() + (r.exc_text or "") + str(r.exc_info or "") for r in caplog.records
    )
    assert MARKER not in logged
    assert "RuntimeError" in logged
