"""请求边界的加固（Codex 第 1 轮审查，PR #44）。

- 同一批里段落 ID 重复：抽取的偏移无法对应到唯一原文，整批 400；
- 字符串里有单独的代理码元（JSON 转义 \\ud835）：无法编码成 UTF-8 输出，整批 400，不在流中途失败；
- 令牌先于任何请求体解析检查：没有令牌时，无论请求体是什么都是 401；
- 请求体不是合法 UTF-8 等解析失败：400，形状与第 0 节一致；
- JSON 布尔值不能当作偏移、置信度或计数（Schema 声明的是 integer / number）。
"""

import copy
import json
from collections.abc import Callable
from typing import Any

import pytest

from tests.contract.helpers import AUTH, load_json, make_client

EXTRACT = "/v1/terms/extract"
TRANSLATE = "/v1/translate"
LONE_SURROGATE = "\\ud835"  # JSON 文本里的转义写法，解码后是单独的高代理码元
JSON_HEADERS = {"content-type": "application/json"}


def _extract_body() -> dict[str, Any]:
    return copy.deepcopy(load_json("terms-extract/request.json"))


def _translate_body() -> dict[str, Any]:
    return copy.deepcopy(load_json("translate/request.json"))


def _raw_with_surrogate(body: dict[str, Any], placeholder: str) -> bytes:
    """把请求体里的占位文本换成单独代理码元的 JSON 转义，得到纯 ASCII 的请求字节。"""
    text = json.dumps(body)
    assert f'"{placeholder}"' in text
    return text.replace(f'"{placeholder}"', f'"{LONE_SURROGATE}"').encode("ascii")


def test_duplicate_segment_ids_in_extract_are_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    body = _extract_body()
    body["segments"][1]["id"] = body["segments"][0]["id"]
    client = make_client(monkeypatch)

    response = client.post(EXTRACT, json=body, headers=AUTH)

    assert response.status_code == 400
    assert response.json() == load_json("errors/bad-request.json")


def _set_extract_text(body: dict[str, Any]) -> None:
    body["segments"][0]["text"] = "PLACEHOLDER"


def _set_translate_text(body: dict[str, Any]) -> None:
    body["segments"][1]["text"] = "PLACEHOLDER"
    body["segments"][1]["bindings"] = []


def _set_binding_source(body: dict[str, Any]) -> None:
    body["segments"][0]["bindings"][0]["source"] = "PLACEHOLDER"


def _set_course_name(body: dict[str, Any]) -> None:
    body["course"]["course_name"] = "PLACEHOLDER"


SURROGATE_CASES = [
    ("抽取的段落原文", EXTRACT, _extract_body, _set_extract_text),
    ("翻译的中间一段原文", TRANSLATE, _translate_body, _set_translate_text),
    ("绑定的 source", TRANSLATE, _translate_body, _set_binding_source),
    ("课程名", EXTRACT, _extract_body, _set_course_name),
]


@pytest.mark.parametrize(
    ("url", "make_body", "mutate"),
    [(u, b, m) for _, u, b, m in SURROGATE_CASES],
    ids=[name for name, _, _, _ in SURROGATE_CASES],
)
def test_lone_surrogates_are_rejected_before_any_output(
    monkeypatch: pytest.MonkeyPatch,
    url: str,
    make_body: Callable[[], dict[str, Any]],
    mutate: Callable[[dict[str, Any]], None],
) -> None:
    body = make_body()
    mutate(body)
    client = make_client(monkeypatch)

    response = client.post(
        url, content=_raw_with_surrogate(body, "PLACEHOLDER"), headers={**AUTH, **JSON_HEADERS}
    )

    assert response.status_code == 400
    assert response.json() == load_json("errors/bad-request.json")


def test_supplementary_characters_written_as_surrogate_pairs_are_fine(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    body = _extract_body()
    body["segments"][0]["text"] = "PLACEHOLDER"
    raw = json.dumps(body).replace('"PLACEHOLDER"', '"\\ud835\\udc65 key"').encode("ascii")
    client = make_client(monkeypatch)

    response = client.post(EXTRACT, content=raw, headers={**AUTH, **JSON_HEADERS})

    assert response.status_code == 200
    occ = response.json()["terms"][0]["occurrences"][0]
    assert (occ["start"], occ["end"]) == (3, 6)


UNAUTHENTICATED_BODIES = [
    ("JSON 语法错误", b'{"segments": '),
    ("不是 UTF-8", b'{"text": "\xff\xfe"}'),
    ("空请求体", b""),
]


@pytest.mark.parametrize("url", [EXTRACT, TRANSLATE])
@pytest.mark.parametrize(
    "raw", [r for _, r in UNAUTHENTICATED_BODIES], ids=[n for n, _ in UNAUTHENTICATED_BODIES]
)
def test_missing_token_wins_over_any_body(
    monkeypatch: pytest.MonkeyPatch, url: str, raw: bytes
) -> None:
    client = make_client(monkeypatch)

    response = client.post(url, content=raw, headers=JSON_HEADERS)

    assert response.status_code == 401
    assert response.json() == load_json("errors/unauthorized.json")


@pytest.mark.parametrize("url", [EXTRACT, TRANSLATE])
def test_undecodable_body_is_bad_request(monkeypatch: pytest.MonkeyPatch, url: str) -> None:
    client = make_client(monkeypatch)

    response = client.post(url, content=b'{"text": "\xff\xfe"}', headers={**AUTH, **JSON_HEADERS})

    assert response.status_code == 400
    assert response.json() == load_json("errors/bad-request.json")


def test_health_still_needs_no_token(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    assert client.get("/v1/health").status_code == 200


def test_unknown_routes_are_still_404(monkeypatch: pytest.MonkeyPatch) -> None:
    client = make_client(monkeypatch)

    assert client.post("/v1/explain", json={}, headers=AUTH).status_code == 404


BINDING = ("segments", 0, "bindings", 0)
BOOLEAN_CASES = [
    ("start 为 false", (*BINDING, "start"), False),
    ("end 为 true", (*BINDING, "end"), True),
    ("confidence 为 true", (*BINDING, "confidence"), True),
]


@pytest.mark.parametrize(
    ("path", "value"), [(p, v) for _, p, v in BOOLEAN_CASES], ids=[n for n, _, _ in BOOLEAN_CASES]
)
def test_booleans_are_not_numbers(
    monkeypatch: pytest.MonkeyPatch, path: tuple[str | int, ...], value: bool
) -> None:
    body = _translate_body()
    target: Any = body
    for key in path[:-1]:
        target = target[key]
    target[path[-1]] = value
    client = make_client(monkeypatch)

    response = client.post(TRANSLATE, json=body, headers=AUTH)

    assert response.status_code == 400


def test_integer_confidence_is_still_accepted(monkeypatch: pytest.MonkeyPatch) -> None:
    body = _translate_body()
    body["segments"][0]["bindings"][0]["confidence"] = 1
    client = make_client(monkeypatch)

    response = client.post(TRANSLATE, json=body, headers=AUTH)

    assert response.status_code == 200
