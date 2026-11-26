"""缓存键 = sha256(供应商, model_id, 渲染后的完整 messages, 采样参数)（ADR-0003 D8）。"""

from dataclasses import replace

import pytest

from app.llm.cache_key import compute_cache_key
from app.llm.types import LlmRequest, Message, SamplingParams

BASE = LlmRequest(
    model_id="deepseek-chat",
    messages=(
        Message(role="system", content="课程：数据结构"),
        Message(role="user", content="A binary heap is a complete binary tree."),
    ),
    params=SamplingParams(),
)
BASE_KEY = compute_cache_key("deepseek", BASE)

VARIANTS: list[tuple[str, str, LlmRequest]] = [
    ("供应商", "other-provider", BASE),
    ("model_id", "deepseek", replace(BASE, model_id="deepseek-reasoner")),
    (
        "messages 内容",
        "deepseek",
        replace(
            BASE,
            messages=(BASE.messages[0], Message(role="user", content="A binary heap is a tree.")),
        ),
    ),
    (
        "messages 角色",
        "deepseek",
        replace(
            BASE,
            messages=(Message(role="user", content=BASE.messages[0].content), BASE.messages[1]),
        ),
    ),
    ("messages 顺序", "deepseek", replace(BASE, messages=tuple(reversed(BASE.messages)))),
    ("messages 条数", "deepseek", replace(BASE, messages=BASE.messages[1:])),
    ("temperature", "deepseek", replace(BASE, params=SamplingParams(temperature=0.7))),
    ("top_p", "deepseek", replace(BASE, params=SamplingParams(top_p=0.9))),
    ("max_tokens", "deepseek", replace(BASE, params=SamplingParams(max_tokens=512))),
    ("response_format", "deepseek", replace(BASE, params=SamplingParams(json_output=True))),
    ("stop", "deepseek", replace(BASE, params=SamplingParams(stop=("\n\n",)))),
]


@pytest.mark.parametrize(("field", "provider", "request_"), VARIANTS, ids=[v[0] for v in VARIANTS])
def test_changing_any_single_input_changes_the_key(
    field: str, provider: str, request_: LlmRequest
) -> None:
    assert compute_cache_key(provider, request_) != BASE_KEY, field


def test_same_input_gives_same_key() -> None:
    rebuilt = LlmRequest(
        model_id="deepseek-chat",
        messages=tuple(Message(role=m.role, content=m.content) for m in BASE.messages),
        params=SamplingParams(),
    )

    assert compute_cache_key("deepseek", rebuilt) == BASE_KEY


def test_key_is_sha256_hex() -> None:
    assert len(BASE_KEY) == 64
    assert all(c in "0123456789abcdef" for c in BASE_KEY)


def test_field_boundaries_cannot_collide() -> None:
    # 直接拼接字符串时 ("ab", "c") 与 ("a", "bc") 会撞键
    left = replace(
        BASE, messages=(Message(role="user", content="ab"), Message(role="user", content="c"))
    )
    right = replace(
        BASE, messages=(Message(role="user", content="a"), Message(role="user", content="bc"))
    )

    assert compute_cache_key("deepseek", left) != compute_cache_key("deepseek", right)


def test_key_does_not_depend_on_unicode_escaping() -> None:
    # 补充平面字符和中文都按原样参与哈希，不同文本不会因转义而相同
    a = replace(BASE, messages=(Message(role="user", content="𝔸 堆"),))
    b = replace(BASE, messages=(Message(role="user", content="𝔸 堆 "),))

    assert compute_cache_key("deepseek", a) != compute_cache_key("deepseek", b)


@pytest.mark.parametrize(
    ("left", "right"),
    [
        (SamplingParams(temperature=0), SamplingParams(temperature=0.0)),
        (SamplingParams(temperature=-0.0), SamplingParams(temperature=0.0)),
        (SamplingParams(temperature=1), SamplingParams(temperature=1.0)),
        (SamplingParams(top_p=1), SamplingParams(top_p=1.0)),
        (SamplingParams(), SamplingParams(top_p=None, max_tokens=None, stop=())),
    ],
    ids=["0 与 0.0", "-0.0 与 0.0", "1 与 1.0", "top_p 1 与 1.0", "默认值与显式缺省"],
)
def test_equal_params_give_same_key(left: SamplingParams, right: SamplingParams) -> None:
    assert compute_cache_key("deepseek", replace(BASE, params=left)) == compute_cache_key(
        "deepseek", replace(BASE, params=right)
    )


def test_stop_order_is_significant() -> None:
    # stop 原样发给上游，顺序不同就当作不同输入
    a = replace(BASE, params=SamplingParams(stop=("a", "b")))
    b = replace(BASE, params=SamplingParams(stop=("b", "a")))

    assert compute_cache_key("deepseek", a) != compute_cache_key("deepseek", b)


@pytest.mark.parametrize(
    "kwargs",
    [{"model_id": ""}, {"messages": ()}],
    ids=["空 model_id", "空 messages"],
)
def test_request_rejects_empty_fields(kwargs: dict[str, object]) -> None:
    fields: dict[str, object] = {"model_id": "m", "messages": BASE.messages}
    fields.update(kwargs)

    with pytest.raises(ValueError):
        LlmRequest(**fields)  # type: ignore[arg-type]
