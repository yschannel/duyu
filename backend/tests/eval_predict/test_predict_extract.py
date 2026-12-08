"""术语抽取评测的真实模型适配器 `scripts/evallib/predict_extract.py`（T-14）。

金标准 `terms` 不进请求、日志和预测文件；预测的出现位置能被 `run-eval.py --suite extract` 读回。
"""

import asyncio
import json
import logging
import sys
from pathlib import Path

import pytest

from app.llm.errors import LlmError, LlmErrorCode
from app.llm.types import Completion, LlmRequest
from app.terms.extractor import LlmTermExtractor
from app.translate.prompt import load_template
from tests.llm.fakes import FakeProvider, make_gateway
from tests.terms.helpers import UPSTREAM_MODEL, answer, completion, model_term, small_lexicon

REPO_ROOT = Path(__file__).resolve().parents[3]
SCRIPTS = REPO_ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.extract import load_predictions, load_segments, score  # noqa: E402
from evallib.predict_extract import predict_rows, write_predictions  # noqa: E402

GOLD_MARKER = "GOLDMARKERqq"


class RecordingProvider(FakeProvider):
    def __init__(self, script: list[Completion | BaseException | str]) -> None:
        super().__init__(script)
        self.contents: list[str] = []

    async def complete(self, request: LlmRequest) -> Completion:
        self.contents += [m.content for m in request.messages]
        return await super().complete(request)


def _segments(tmp_path: Path) -> Path:
    rows = [
        {
            "id": "x-0001",
            "course": "数据结构",
            "role": "BODY",
            "text": "A splay tree is a heap.",
            "terms": ["splay tree", "heap"],
            "note": GOLD_MARKER,
        },
        {
            "id": "x-0002",
            "course": "数据结构",
            "role": "BODY",
            "text": "Each key is compared.",
            "terms": ["key"],
        },
    ]
    path = tmp_path / "seg.jsonl"
    path.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
    return path


def _extractor(provider: FakeProvider) -> LlmTermExtractor:
    return LlmTermExtractor(
        make_gateway(provider, max_attempts=1),
        lexicon=small_lexicon(),
        model_id="deepseek-flash",
        template=load_template("extract.v1"),
    )


def test_predictions_round_trip_and_gold_stays_out(
    tmp_path: Path, caplog: pytest.LogCaptureFixture
) -> None:
    caplog.set_level(logging.DEBUG)
    segments = _segments(tmp_path)
    items = load_segments(segments)
    provider = RecordingProvider(
        [completion(answer(model_term("splay tree", segment_id="x-0001")))]
    )
    rows = asyncio.run(predict_rows(items, _extractor(provider), subject="CS"))
    output = tmp_path / "pred.jsonl"
    write_predictions(rows, output, segments=segments)

    assert provider.calls == 1
    assert "terms" not in json.loads(provider.contents[1])["segments"][0]
    assert GOLD_MARKER not in "".join(provider.contents) + caplog.text
    assert GOLD_MARKER not in output.read_text(encoding="utf-8")
    result = score(items, load_predictions(output, items))
    assert (result.tp, result.fp, result.fn) == (3, 0, 0)
    assert rows[0]["model_id"] == UPSTREAM_MODEL
    assert {s["authority"] for s in rows[0]["spans"]} == {"MODEL", "STANDARD"}


def test_failed_batch_writes_error_rows(tmp_path: Path) -> None:
    items = load_segments(_segments(tmp_path))
    error = LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "down")
    rows = asyncio.run(predict_rows(items, _extractor(FakeProvider([error])), subject="CS"))
    assert rows == [
        {"id": "x-0001", "spans": [], "error": "UPSTREAM_UNAVAILABLE"},
        {"id": "x-0002", "spans": [], "error": "UPSTREAM_UNAVAILABLE"},
    ]
