"""网关对象的 repr 不展开原文和模型输出，防止意外打进日志或异常信息。"""

from app.llm.types import Completion, LlmResult, Message, Usage
from tests.llm.fakes import make_request

MARKER = "SECRET_MARKER_a91c"


def test_reprs_hide_message_content_and_output_text() -> None:
    usage = Usage(input_tokens=1, output_tokens=1)
    objects = [
        Message(role="user", content=MARKER),
        make_request(MARKER),
        Completion(text=MARKER, finish_reason="stop", model_id="m", usage=usage),
        LlmResult(
            text=MARKER,
            finish_reason="stop",
            provider="deepseek",
            model_id="m",
            usage=usage,
            cache_key="k" * 64,
            cached=False,
        ),
    ]

    for obj in objects:
        assert MARKER not in repr(obj), type(obj).__name__
        assert MARKER not in str(obj), type(obj).__name__


def test_repr_still_shows_non_sensitive_fields() -> None:
    assert "role='user'" in repr(Message(role="user", content=MARKER))
