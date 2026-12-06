"""种子词库（T-13）：加载与校验。格式见 backend/data/README.md。"""

import json
from pathlib import Path
from typing import Any

import pytest

from app.terms.seed import (
    GLOSS_MAX_LEN,
    MIN_DEFAULT_ENTRIES,
    SeedLexiconError,
    Topic,
    lemma_key,
    load_default_seed_lexicon,
    load_seed_lexicon,
)


def _entry(lemma: str, **overrides: object) -> dict[str, Any]:
    entry: dict[str, Any] = {
        "lemma": lemma,
        "subject_tag": "ds",
        "topic": "heap",
        "translation": "二叉堆",
        "gloss": "满足堆序性质的完全二叉树",
    }
    entry.update(overrides)
    return entry


def _write(tmp_path: Path, entries: object, version: object = 1) -> Path:
    path = tmp_path / "seed.json"
    path.write_text(
        json.dumps({"version": version, "entries": entries}, ensure_ascii=False),
        encoding="utf-8",
    )
    return path


# ---- 真实词库 ----


def test_real_seed_file_loads_and_covers_all_topics() -> None:
    lexicon = load_default_seed_lexicon()
    assert len(lexicon.entries) >= 150
    assert {entry.subject_tag for entry in lexicon.entries} == {"ds"}
    counts = {topic: 0 for topic in Topic}
    for entry in lexicon.entries:
        counts[entry.topic] += 1
    required = set(Topic) - {Topic.GENERAL}
    assert all(counts[topic] >= 5 for topic in required), counts


# ---- lemmaKey 规则（data-model.md 第 1 节） ----


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("binary heap", "binary heap"),
        ("Binary Heap", "binary heap"),
        ("  binary   heap  ", "binary heap"),
        ("binary\u00a0heap", "binary heap"),
        ("binary\t\nheap", "binary heap"),
        ("B+ Tree", "b+ tree"),
        # Kotlin Char.isWhitespace() 不把 U+0085 当空白，lemmaKey 两端要一致
        ("binary\u0085heap", "binary\u0085heap"),
    ],
)
def test_lemma_key(raw: str, expected: str) -> None:
    assert lemma_key(raw) == expected


# ---- 合法输入 ----


def test_gloss_at_length_limit_is_accepted(tmp_path: Path) -> None:
    gloss = "长" * GLOSS_MAX_LEN
    lexicon = load_seed_lexicon(_write(tmp_path, [_entry("binary heap", gloss=gloss)]))
    assert lexicon.entries[0].gloss == gloss


def test_same_lemma_in_different_subjects_is_allowed(tmp_path: Path) -> None:
    entries = [
        _entry("key", translation="关键字"),
        _entry("key", subject_tag="crypto", translation="密钥"),
    ]
    assert len(load_seed_lexicon(_write(tmp_path, entries)).entries) == 2


def test_lookup_by_lemma_and_alias_ignores_case_and_spacing(tmp_path: Path) -> None:
    entries = [
        _entry(
            "binary search tree",
            topic="tree",
            translation="二叉查找树",
            aliases=["BST", "binary sort tree"],
        )
    ]
    lexicon = load_seed_lexicon(_write(tmp_path, entries))
    for surface in ("binary search tree", "Binary  Search Tree", "bst", "binary sort tree"):
        found = lexicon.find("ds", surface)
        assert found is not None and found.lemma == "binary search tree", surface
    assert lexicon.find("crypto", "BST") is None
    assert lexicon.find("ds", "binary tree") is None


# ---- 词库坏了：加载失败，错误信息指出是哪一条 ----

BAD_ENTRIES: list[tuple[str, list[dict[str, Any]], list[str]]] = [
    (
        "缺字段",
        [_entry("heap"), {k: v for k, v in _entry("binary heap").items() if k != "translation"}],
        ["entries[1]", "binary heap", "translation"],
    ),
    ("lemma 为空", [_entry("")], ["entries[0]", "lemma"]),
    ("lemma 只有空白", [_entry("   ")], ["entries[0]", "lemma"]),
    ("translation 为空", [_entry("heap", translation="")], ["entries[0]", "heap", "translation"]),
    ("gloss 为空", [_entry("heap", gloss=" ")], ["entries[0]", "heap", "gloss"]),
    ("subject_tag 为空", [_entry("heap", subject_tag="")], ["entries[0]", "subject_tag"]),
    (
        "gloss 超长",
        [_entry("heap", gloss="长" * (GLOSS_MAX_LEN + 1))],
        ["entries[0]", "heap", "gloss"],
    ),
    ("lemma 首尾有空白", [_entry(" heap")], ["entries[0]", "lemma"]),
    ("lemma 连续空白", [_entry("binary  heap")], ["entries[0]", "lemma"]),
    ("单个变量", [_entry("n")], ["entries[0]", "lemma"]),
    ("加法表达式", [_entry("x+y")], ["entries[0]", "lemma"]),
    ("减法表达式", [_entry("x - y")], ["entries[0]", "lemma"]),
    ("带单字母变量的式子", [_entry("n log n")], ["entries[0]", "lemma"]),
    ("两个单字母", [_entry("x y")], ["entries[0]", "lemma"]),
    ("别名是加法表达式", [_entry("heap", aliases=["x+y"])], ["entries[0]", "aliases"]),
    ("别名是减法表达式", [_entry("heap", aliases=["x - y"])], ["entries[0]", "aliases"]),
    ("gloss 没有中文", [_entry("heap", gloss="123")], ["entries[0]", "gloss"]),
    ("公式", [_entry("O(n log n)")], ["entries[0]", "lemma"]),
    ("符号", [_entry("Θ")], ["entries[0]", "lemma"]),
    ("别名是单个变量", [_entry("heap", aliases=["x"])], ["entries[0]", "heap", "aliases"]),
    ("别名是空串", [_entry("heap", aliases=[""])], ["entries[0]", "heap", "aliases"]),
    ("译名没有中文", [_entry("heap", translation="heap")], ["entries[0]", "translation"]),
    ("未知字段", [_entry("heap", note="x")], ["entries[0]", "heap", "note"]),
    ("未知主题", [_entry("heap", topic="misc")], ["entries[0]", "heap", "topic"]),
    ("字段类型错", [_entry("heap", aliases="h")], ["entries[0]", "heap", "aliases"]),
    ("条目不是对象", [_entry("heap"), "binary heap"], ["entries[1]"]),
    (
        "lemmaKey 重复",
        [_entry("binary heap"), _entry("heap"), _entry("Binary Heap")],
        ["entries[2]", "Binary Heap", "entries[0]", "重复"],
    ),
    (
        "别名与其他条目的 lemma 冲突",
        [_entry("heap"), _entry("binary heap", aliases=["Heap"])],
        ["entries[1]", "binary heap", "entries[0]", "Heap"],
    ),
    (
        "别名与其他条目的别名冲突",
        [_entry("min-heap", aliases=["min heap"]), _entry("minimum heap", aliases=["Min Heap"])],
        ["entries[1]", "minimum heap", "entries[0]", "Min Heap"],
    ),
    (
        "先出现别名、后出现同名 lemma",
        [_entry("binary heap", aliases=["bin heap"]), _entry("Bin Heap")],
        ["entries[1]", "Bin Heap", "entries[0]", "bin heap"],
    ),
    (
        "别名与自己的 lemma 相同",
        [_entry("binary heap", aliases=["Binary Heap"])],
        ["entries[0]", "binary heap", "Binary Heap"],
    ),
    (
        "同一条目别名重复",
        [_entry("binary heap", aliases=["bin heap", "Bin Heap"])],
        ["entries[0]", "binary heap", "Bin Heap"],
    ),
]


@pytest.mark.parametrize(
    ("entries", "fragments"),
    [(entries, fragments) for _, entries, fragments in BAD_ENTRIES],
    ids=[case_id for case_id, _, _ in BAD_ENTRIES],
)
def test_bad_entries_fail_with_location(
    tmp_path: Path, entries: list[dict[str, Any]], fragments: list[str]
) -> None:
    with pytest.raises(SeedLexiconError) as excinfo:
        load_seed_lexicon(_write(tmp_path, entries))
    message = str(excinfo.value)
    for fragment in fragments:
        assert fragment in message, (fragment, message)


BAD_FILES: list[tuple[str, bytes, str]] = [
    ("JSON 语法错", b'{"version": 1, "entries": [', "JSON"),
    ("不是 UTF-8", '{"version": 1, "entries": [], "x": "堆"}'.encode("gbk"), "UTF-8"),
    ("带 BOM", '﻿{"version": 1, "entries": []}'.encode(), "BOM"),
    ("对象里键重复", b'{"version": 1, "version": 1, "entries": []}', "version"),
    ("顶层不是对象", b"[]", "顶层"),
    ("缺 entries", b'{"version": 1}', "entries"),
    ("entries 不是数组", b'{"version": 1, "entries": {}}', "entries"),
    ("版本不支持", b'{"version": 2, "entries": []}', "version"),
    ("版本是布尔值", b'{"version": true, "entries": []}', "version"),
    ("版本是小数", b'{"version": 1.0, "entries": []}', "version"),
    ("顶层多余字段", b'{"version": 1, "entries": [], "extra": 1}', "extra"),
]


@pytest.mark.parametrize(
    ("content", "fragment"),
    [(content, fragment) for _, content, fragment in BAD_FILES],
    ids=[case_id for case_id, _, _ in BAD_FILES],
)
def test_bad_files_fail(tmp_path: Path, content: bytes, fragment: str) -> None:
    path = tmp_path / "seed.json"
    path.write_bytes(content)
    with pytest.raises(SeedLexiconError) as excinfo:
        load_seed_lexicon(path)
    assert fragment in str(excinfo.value)
    assert str(path) in str(excinfo.value)


def test_missing_file_fails(tmp_path: Path) -> None:
    with pytest.raises(SeedLexiconError):
        load_seed_lexicon(tmp_path / "missing.json")


@pytest.mark.parametrize(
    "lemma",
    [
        "B+ tree",
        "B+-tree",
        "max-heap",
        "d-ary heap",
        "k-way merge",
        "Prim's algorithm",
        "2-3 tree",
        "k-d tree",
        "s-t cut",
        "BST",
    ],
)
def test_legitimate_term_shapes_are_accepted(tmp_path: Path, lemma: str) -> None:
    # lemma 和别名各用原始词形单独加载一次，别名不额外拼词，免得拼进去的词充当核心词
    as_lemma = load_seed_lexicon(_write(tmp_path, [_entry(lemma)]))
    assert as_lemma.entries[0].lemma == lemma
    as_alias = load_seed_lexicon(_write(tmp_path, [_entry("binary heap", aliases=[lemma])]))
    assert as_alias.entries[0].aliases == (lemma,)


def test_duplicate_key_inside_entry_is_located(tmp_path: Path) -> None:
    path = tmp_path / "seed.json"
    first = json.dumps(_entry("heap"), ensure_ascii=False)
    second = (
        '{"lemma": "binary heap", "subject_tag": "ds", "topic": "heap", '
        '"translation": "二叉堆", "gloss": "甲", "gloss": "乙"}'
    )
    path.write_text(f'{{"version": 1, "entries": [{first}, {second}]}}', encoding="utf-8")
    with pytest.raises(SeedLexiconError) as excinfo:
        load_seed_lexicon(path)
    message = str(excinfo.value)
    for fragment in (str(path), "entries[1]", "binary heap", "gloss", "重复"):
        assert fragment in message, (fragment, message)


def test_default_lexicon_requires_minimum_size(tmp_path: Path) -> None:
    path = _write(tmp_path, [_entry("heap")])
    assert len(load_seed_lexicon(path).entries) == 1
    with pytest.raises(SeedLexiconError) as excinfo:
        load_seed_lexicon(path, min_entries=MIN_DEFAULT_ENTRIES)
    assert str(MIN_DEFAULT_ENTRIES) in str(excinfo.value)


# 数学表达式：没有"核心词"（≥ 3 个字母、纯字母、不是数学函数名）就不是术语
FORMULAS = ["a-b", "x-y", "n-m", "x2-y2", "log n", "log2 n", "n log n", "lg n", "max", "ab"]


@pytest.mark.parametrize("formula", FORMULAS)
@pytest.mark.parametrize("field", ["lemma", "aliases"])
def test_formulas_are_rejected(tmp_path: Path, field: str, formula: str) -> None:
    entry = _entry(formula) if field == "lemma" else _entry("heap", aliases=[formula])
    with pytest.raises(SeedLexiconError) as excinfo:
        load_seed_lexicon(_write(tmp_path, [entry]))
    message = str(excinfo.value)
    assert "entries[0]" in message and field in message, message
