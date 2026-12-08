"""标注准备脚本 `scripts/evallib/annotate_extract.py` 的纯函数：切段、过滤、抽样、解析预标。"""

import json
import sys
from pathlib import Path

import pytest

REPO_ROOT = Path(__file__).resolve().parents[3]
SCRIPTS = REPO_ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from evallib.annotate_extract import (  # noqa: E402
    _FORMULA,
    FORMULA_QUOTA,
    TOTAL,
    expand_ligatures,
    find_pdftotext,
    paragraphs,
    parse_annotation,
    pick,
    usable,
)
from evallib.terms import EvalError  # noqa: E402

BODY = "A binary heap stores its elements in an array so that each parent is no larger. " * 4


def test_paragraphs_join_lines_and_drop_hyphenated_breaks() -> None:
    raw = "first line\nsecond line\n\nbroken hy-\nphen here\n\fthird"
    assert paragraphs(raw) == ["first line second line", "third"]


@pytest.mark.parametrize(
    ("text", "ok"),
    [
        (BODY, True),
        ("too short", False),
        ("Exercise 3.1. " + BODY, False),
        (BODY + "\nint x = 0;", False),
        ("二叉堆" * 120, False),
    ],
)
def test_usable(text: str, ok: bool) -> None:
    assert usable(text) is ok


def test_pick_is_deterministic_and_keeps_formula_quota() -> None:
    plain = [f"{BODY} plain {i}" for i in range(40)]
    formula = [f"{BODY} the cost is O(n) when n = {i}" for i in range(8)]
    first, second = pick(plain + formula), pick(plain + formula)
    assert first == second
    assert len(first) == TOTAL == len(set(first))
    assert sum(bool(_FORMULA.search(t)) for t in first) >= FORMULA_QUOTA


def test_pick_needs_enough_paragraphs() -> None:
    with pytest.raises(EvalError, match="不够"):
        pick([BODY])


def test_parse_annotation_keeps_only_surfaces_found_in_text() -> None:
    texts = {"ext-0001": "A binary heap and a key.", "ext-0002": "Nothing here."}
    raw = json.dumps(
        {
            "terms": [
                {"id": "ext-0001", "surface": "binary heap"},
                {"id": "ext-0001", "surface": "binary heap"},
                {"id": "ext-0001", "surface": "splay tree"},
                {"id": "ext-0009", "surface": "key"},
                {"id": "ext-0001", "surface": "key"},
            ]
        }
    )
    assert parse_annotation(raw, texts) == {"ext-0001": ["binary heap", "key"], "ext-0002": []}


def test_parse_annotation_rejects_non_json() -> None:
    with pytest.raises(EvalError):
        parse_annotation("oops", {"ext-0001": "x"})


def test_explicit_pdftotext_must_exist(tmp_path: Path) -> None:
    with pytest.raises(EvalError, match="不存在"):
        find_pdftotext(tmp_path / "missing.exe")
    tool = tmp_path / "pdftotext.exe"
    tool.write_bytes(b"")
    assert find_pdftotext(tool) == str(tool)


def test_parse_annotation_tolerates_fences_and_surrounding_text() -> None:
    texts = {"ext-0001": "A binary heap."}
    raw = 'Here you go:\n```json\n{"terms": [{"id": "ext-0001", "surface": "binary heap"}]}\n```'
    assert parse_annotation(raw, texts) == {"ext-0001": ["binary heap"]}


def _fake_gateway(*texts: str):  # noqa: ANN202
    from app.llm.types import Completion, Usage
    from tests.llm.fakes import FakeProvider, make_gateway

    script = [
        Completion(text=t, finish_reason="length", model_id="m", usage=Usage(1, 1)) for t in texts
    ]
    provider = FakeProvider(script)
    return make_gateway(provider, max_attempts=1), provider


def test_annotate_retries_once_after_bad_answer() -> None:
    import asyncio

    from evallib.annotate_extract import annotate

    good = json.dumps({"terms": [{"id": "ext-0001", "surface": "binary heap"}]})
    gateway, provider = _fake_gateway('{"terms": [', good)
    texts = {"ext-0001": "A binary heap."}
    assert asyncio.run(annotate(gateway, "m", "数据结构", texts)) == {"ext-0001": ["binary heap"]}
    assert provider.calls == 2


def test_annotate_error_reports_reason_without_content() -> None:
    import asyncio

    from evallib.annotate_extract import annotate

    gateway, _ = _fake_gateway('{"terms": [SECRETTEXT', '{"terms": [SECRETTEXT')
    with pytest.raises(EvalError) as info:
        asyncio.run(annotate(gateway, "m", "数据结构", {"ext-0001": "A binary heap."}))
    assert "finish_reason=length" in str(info.value)
    assert "SECRETTEXT" not in str(info.value)


def test_annotate_all_falls_back_to_single_paragraphs() -> None:
    import asyncio

    from evallib.annotate_extract import annotate_all

    one = json.dumps({"terms": [{"id": "ext-0001", "surface": "binary heap"}]})
    # 整批两次都空 → 第 1 段单独成功 → 第 2 段单独两次都空
    gateway, provider = _fake_gateway("", "", one, "", "")
    texts = {"ext-0001": "A binary heap.", "ext-0002": "A splay tree."}
    terms, failed = asyncio.run(annotate_all(gateway, "m", "数据结构", texts))
    assert terms == {"ext-0001": ["binary heap"], "ext-0002": []}
    assert failed == ["ext-0002"]
    assert provider.calls == 5


def test_ligatures_are_expanded() -> None:
    assert expand_ligatures("a pre\ufb01x trade-o\ufb00 su\ufb03x") == (
        "a prefix trade-off suffix",
        3,
    )
    assert paragraphs("the \ufb01rst line") == ["the first line"]
