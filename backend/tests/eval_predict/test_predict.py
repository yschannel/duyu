"""评测的真实模型适配器 `scripts/evallib/predict.py`（T-09）。

T-07 Codex 第 5 条转入：`accepted`（标准译法）不进请求、日志和预测文件。
预测文件只记 id、模型输出、上游实际返回的模型和提示词版本，打分仍由
`run-eval.py --model fake --predictions` 完成，同一批预测可以对冻结版和补标后的新版各算一次。
"""

import asyncio
import json
import logging
import sys
from pathlib import Path

import pytest

from app.llm.errors import LlmError, LlmErrorCode
from app.llm.types import Completion, LlmRequest
from app.translate.llm_translator import LlmTranslator
from app.translate.prompt import load_template
from tests.llm.fakes import FakeProvider, make_gateway
from tests.translate.helpers import UPSTREAM_MODEL, answer, completion

REPO_ROOT = Path(__file__).resolve().parents[3]
SCRIPTS = REPO_ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.predict import predict_rows, term_input, write_predictions  # noqa: E402
from evallib.terms import EvalError, TermItem  # noqa: E402

ACCEPTED_MARKER = "ACCEPTED_MARKER_3f8a"


def _item(item_id: str, term: str, context: str) -> TermItem:
    return TermItem(
        id=item_id,
        term=term,
        context=context,
        accepted=[ACCEPTED_MARKER, "二叉堆"],
        course="数据结构",
    )


class RecordingProvider(FakeProvider):
    def __init__(self, script: list[Completion | BaseException | str]) -> None:
        super().__init__(script)
        self.requests: list[LlmRequest] = []

    async def complete(self, request: LlmRequest) -> Completion:
        self.requests.append(request)
        return await super().complete(request)


def _translator(provider: FakeProvider) -> LlmTranslator:
    return LlmTranslator(
        make_gateway(provider, max_attempts=1),
        model_id="deepseek-flash",
        template=load_template("translate.v1"),
    )


def test_term_input_marks_term_without_translation() -> None:
    seg = term_input(_item("ds-1", "Binary Heap", "A binary heap is a tree."))
    assert seg.id == "ds-1"
    assert seg.text == "A binary heap is a tree."
    (b,) = seg.bindings
    assert b.translation is None
    assert seg.text[b.start : b.end] == "binary heap"
    assert b.source == "Binary Heap"


def test_term_not_found_in_context_is_listed_unmarked() -> None:
    (b,) = term_input(_item("ds-1", "heaps", "A binary heap is a tree.")).bindings
    assert (b.start, b.end) == (0, 0)


def test_rows_never_contain_accepted(caplog: pytest.LogCaptureFixture) -> None:
    items = [
        _item("ds-1", "binary heap", "A binary heap is a tree."),
        _item("ds-2", "binary heap", "Every binary heap has a root."),
        _item("ds-3", "binary heap", "A binary heap is complete."),
    ]
    provider = RecordingProvider(
        [
            completion(answer("二叉堆是一棵树。", "二叉堆")),
            LlmError(LlmErrorCode.CONTENT_BLOCKED, "blocked"),
            completion(answer("二元堆是完全的。", "二元堆")),
        ]
    )
    with caplog.at_level(logging.DEBUG):
        rows = asyncio.run(predict_rows(items, _translator(provider), subject="CS"))

    assert rows == [
        {
            "id": "ds-1",
            "output": "二叉堆",
            "model_id": UPSTREAM_MODEL,
            "prompt_version": "translate.v1",
        },
        {"id": "ds-2", "output": "", "error": "CONTENT_BLOCKED"},
        {
            "id": "ds-3",
            "output": "二元堆",
            "model_id": UPSTREAM_MODEL,
            "prompt_version": "translate.v1",
        },
    ]
    sent = "\n".join(m.content for r in provider.requests for m in r.messages)
    assert "binary heap" in sent  # 请求确实被记录到了
    assert ACCEPTED_MARKER not in sent
    assert "二叉堆" not in sent  # 标准译法的任何一项都不进请求
    logged = "\n".join(r.getMessage() for r in caplog.records)
    assert ACCEPTED_MARKER not in logged
    assert ACCEPTED_MARKER not in json.dumps(rows, ensure_ascii=False)


def test_write_predictions_refuses_to_overwrite_benchmark(tmp_path: Path) -> None:
    bench = tmp_path / "terms.jsonl"
    bench.write_text("x", encoding="utf-8")
    with pytest.raises(EvalError):
        write_predictions([{"id": "a", "output": "b"}], bench, benchmark=bench)
    assert bench.read_text(encoding="utf-8") == "x"


def test_write_predictions_jsonl(tmp_path: Path) -> None:
    out = tmp_path / "pred.jsonl"
    rows = [{"id": "a", "output": "二叉堆"}, {"id": "b", "output": ""}]
    write_predictions(rows, out, benchmark=tmp_path / "terms.jsonl")
    lines = out.read_text(encoding="utf-8").splitlines()
    assert [json.loads(line) for line in lines] == rows
