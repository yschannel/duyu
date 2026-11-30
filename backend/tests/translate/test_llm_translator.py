"""经网关的真实翻译实现：每段一次调用，matched = false 时同一段修复一次（接口文档第 3 节）。"""

import asyncio
import logging
from dataclasses import dataclass

import pytest

from app.contract.common import SuspectKind
from app.llm.errors import LlmError, LlmErrorCode
from app.llm.types import Completion, LlmRequest
from app.services.types import SegmentTranslation, TranslateInput
from app.translate.llm_translator import (
    CONFIDENCE_MATCHED,
    CONFIDENCE_MISMATCH,
    CONFIDENCE_REPAIRED,
    LlmTranslator,
)
from app.translate.prompt import load_template
from tests.llm.fakes import FakeProvider, make_gateway
from tests.translate.helpers import (
    COURSE,
    TEXT,
    UPSTREAM_MODEL,
    answer,
    binding,
    completion,
    segment,
)

B1 = binding("binary heap", "二叉堆")
B2 = binding("complete binary tree", "完全二叉树")
GOOD = answer("二叉堆是一棵完全二叉树。", "二叉堆", "完全二叉树")
WRONG = answer("二元堆是一棵完全二叉树。", "二元堆", "完全二叉树")
STILL_WRONG = answer("二元堆是完全二叉树。", "二元堆", "完全二叉树")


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


def _run(translator: LlmTranslator, seg: TranslateInput) -> SegmentTranslation:
    return asyncio.run(translator.translate(COURSE, "zh-CN", seg))


@dataclass(frozen=True)
class Case:
    name: str
    replies: tuple[str, ...]
    calls: int
    text: str
    matched: tuple[bool, bool]
    confidence: float
    mismatch_sources: tuple[str, ...]


CASES = [
    Case("first-ok", (GOOD,), 1, "二叉堆是一棵完全二叉树。", (True, True), CONFIDENCE_MATCHED, ()),
    Case(
        "repaired",
        (WRONG, GOOD),
        2,
        "二叉堆是一棵完全二叉树。",
        (True, True),
        CONFIDENCE_REPAIRED,
        (),
    ),
    Case(
        "repair-failed",
        (WRONG, STILL_WRONG),
        2,
        "二元堆是完全二叉树。",
        (False, True),
        CONFIDENCE_MISMATCH,
        ("binary heap",),
    ),
    Case(
        "invalid-then-ok",
        ("not json", GOOD),
        2,
        "二叉堆是一棵完全二叉树。",
        (True, True),
        CONFIDENCE_REPAIRED,
        (),
    ),
    # 修复的回答不合格式：保留第一次的译文，照常输出疑点
    Case(
        "repair-invalid",
        (WRONG, "not json"),
        2,
        "二元堆是一棵完全二叉树。",
        (False, True),
        CONFIDENCE_MISMATCH,
        ("binary heap",),
    ),
]


@pytest.mark.parametrize("case", CASES, ids=[c.name for c in CASES])
def test_term_mismatch_repair(case: Case) -> None:
    provider = RecordingProvider([completion(r) for r in case.replies])
    result = _run(_translator(provider), segment(B1, B2))
    assert provider.calls == case.calls
    assert result.text == case.text
    assert tuple(u.matched for u in result.term_usage) == case.matched
    assert result.confidence == case.confidence
    flags = [f for f in result.flags if f.kind is SuspectKind.TERM_MISMATCH]
    assert tuple(TEXT[f.source_start : f.source_end] for f in flags) == case.mismatch_sources
    assert result.model_id == UPSTREAM_MODEL
    assert result.prompt_version == "translate.v1"
    assert result.input_tokens == 100 * case.calls
    assert result.output_tokens == 20 * case.calls
    if case.calls == 2:
        first, second = provider.requests
        # 修复是同一段的第二次调用：带上第一次的对话和回答
        assert second.messages[: len(first.messages)] == first.messages
        assert second.messages[len(first.messages)].role == "assistant"


@pytest.mark.parametrize(
    ("first", "want"),
    [
        # 首稿可用：降级为首稿并照常输出疑点，不因修复调用失败丢掉整段
        (WRONG, "draft"),
        # 首稿也不合格式：没有可用的译文，该段失败
        ("not json", "error"),
    ],
    ids=["draft-usable", "draft-invalid"],
)
def test_repair_call_failure(first: str, want: str) -> None:
    provider = RecordingProvider(
        [completion(first), LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "down")]
    )
    translator = _translator(provider)
    if want == "error":
        with pytest.raises(LlmError) as exc:
            _run(translator, segment(B1, B2))
        assert exc.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE
        return
    result = _run(translator, segment(B1, B2))
    assert provider.calls == 2
    assert result.text == "二元堆是一棵完全二叉树。"
    assert result.confidence == CONFIDENCE_MISMATCH
    assert [f.kind for f in result.flags] == [SuspectKind.TERM_MISMATCH]
    assert result.input_tokens == 100  # 失败的修复调用没有用量
    assert result.cached is False


def test_cached_only_when_no_outbound_call() -> None:
    """Codex 第 2 轮后续改进：cached 表示本次请求这一段没有任何出站调用。

    第二次请求时首稿命中缓存，但修复调用又出站了一次（并失败）：不算缓存命中。
    """
    provider = RecordingProvider(
        [
            completion(WRONG),
            LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "down"),
            LlmError(LlmErrorCode.UPSTREAM_UNAVAILABLE, "down"),
        ]
    )
    translator = _translator(provider)
    _run(translator, segment(B1, B2))
    again = _run(translator, segment(B1, B2))
    assert provider.calls == 3
    assert again.cached is False
    assert again.input_tokens == 0  # 首稿命中缓存没有消耗，失败的修复调用没有用量


def test_both_answers_invalid_is_segment_failure() -> None:
    provider = RecordingProvider([completion("not json"), completion("{}")])
    with pytest.raises(LlmError) as exc:
        _run(_translator(provider), segment(B1))
    assert exc.value.code is LlmErrorCode.UPSTREAM_UNAVAILABLE
    assert provider.calls == 2


def test_no_bindings_single_call() -> None:
    provider = RecordingProvider([completion(answer("二叉堆是一棵完全二叉树。"))])
    result = _run(_translator(provider), segment())
    assert provider.calls == 1
    assert result.term_usage == ()
    assert result.confidence == CONFIDENCE_MATCHED


def test_upstream_error_propagates() -> None:
    provider = RecordingProvider([LlmError(LlmErrorCode.CONTENT_BLOCKED, "blocked")])
    with pytest.raises(LlmError) as exc:
        _run(_translator(provider), segment(B1))
    assert exc.value.code is LlmErrorCode.CONTENT_BLOCKED


def test_request_uses_configured_model_and_json_mode() -> None:
    provider = RecordingProvider([completion(GOOD)])
    _run(_translator(provider), segment(B1, B2))
    request = provider.requests[0]
    assert request.model_id == "deepseek-flash"
    assert request.params.json_output is True
    assert request.params.temperature == 0.0


def test_only_confidence_changed_hits_cache() -> None:
    provider = RecordingProvider([completion(GOOD)])
    translator = _translator(provider)
    first = _run(translator, segment(binding("binary heap", "二叉堆", confidence=0.9), B2))
    second = _run(translator, segment(binding("binary heap", "二叉堆", confidence=0.2), B2))
    assert provider.calls == 1
    assert first.cached is False
    assert second.cached is True
    assert second.text == first.text
    assert second.model_id == UPSTREAM_MODEL


def test_repaired_segment_cached_as_a_whole() -> None:
    provider = RecordingProvider([completion(WRONG), completion(GOOD)])
    translator = _translator(provider)
    _run(translator, segment(B1, B2))
    again = _run(translator, segment(B1, B2))
    assert provider.calls == 2
    assert again.cached is True
    assert again.confidence == CONFIDENCE_REPAIRED


def test_logs_do_not_contain_text(caplog: pytest.LogCaptureFixture) -> None:
    provider = RecordingProvider([completion(WRONG), completion(STILL_WRONG)])
    with caplog.at_level(logging.DEBUG):
        _run(_translator(provider), segment(B1, B2))
    logged = "\n".join(r.getMessage() for r in caplog.records)
    for secret in (TEXT, "binary heap", "二元堆", "二叉堆"):
        assert secret not in logged
    assert "a1b2c3d4e5f60718" in logged
