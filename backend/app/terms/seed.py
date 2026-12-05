"""学科种子词库：加载与校验（格式见 backend/data/README.md）。

词库坏了（JSON 错、缺字段、重复、冲突）一律抛 `SeedLexiconError`，错误信息带文件路径、
`entries[i]` 和 lemma，不静默跳过任何一条。命中词库的义项在 T-14 里标 `authority = STANDARD`。
"""

import json
import re
from enum import StrEnum
from functools import lru_cache
from pathlib import Path
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

SUPPORTED_VERSION = 1
GLOSS_MAX_LEN = 60
DEFAULT_SEED_PATH = Path(__file__).resolve().parents[2] / "data" / "seed_cs.json"

# 术语只收英文词形：字母、数字、空格、撇号、加号、连字符，且至少两个字母。
# 这样单个变量（n、x）、符号（Θ）和公式（O(n log n)）都进不来（AGENTS.md 第 5 节）。
_TERM_SHAPE = re.compile(r"[A-Za-z0-9'+\- ]+")
_CJK = re.compile(r"[一-鿿]")


class Topic(StrEnum):
    GENERAL = "general"
    COMPLEXITY = "complexity"
    LINEAR_LIST = "linear_list"
    STACK_QUEUE = "stack_queue"
    TREE = "tree"
    HEAP = "heap"
    HASH = "hash"
    GRAPH = "graph"
    SORT = "sort"
    SEARCH = "search"


class SeedLexiconError(ValueError):
    """种子词库无法加载；消息指出是哪个文件、哪一条。"""


def lemma_key(lemma: str) -> str:
    """data-model.md 第 1 节：转小写、合并连续空白（含 U+00A0）、去首尾空白。"""
    return " ".join(lemma.split()).lower()


def _check_term(value: str) -> str:
    if not value.strip():
        raise ValueError("不能为空")
    if value != " ".join(value.split()):
        raise ValueError(f"{value!r} 首尾不能有空白，中间不能有连续空白")
    if not _TERM_SHAPE.fullmatch(value) or sum(c.isalpha() for c in value) < 2:
        raise ValueError(f"{value!r} 不是术语：只收英文词形，不收单个变量、符号或公式")
    return value


def _check_text(value: str) -> str:
    if not value.strip():
        raise ValueError("不能为空")
    if value != value.strip():
        raise ValueError(f"{value!r} 首尾不能有空白")
    return value


class SeedEntry(BaseModel):
    # 不开 strict：JSON 里的字符串要能转成 Topic、数组要能转成 tuple；
    # Pydantic v2 宽松模式也不会把数字转成字符串、把字符串当成序列。
    model_config = ConfigDict(extra="forbid", frozen=True)

    lemma: str
    subject_tag: str = Field(pattern=r"^[a-z][a-z0-9_]*$")
    topic: Topic
    translation: str
    gloss: str = Field(max_length=GLOSS_MAX_LEN)
    aliases: tuple[str, ...] = ()

    @field_validator("lemma")
    @classmethod
    def _lemma(cls, value: str) -> str:
        return _check_term(value)

    @field_validator("aliases")
    @classmethod
    def _aliases(cls, value: tuple[str, ...]) -> tuple[str, ...]:
        return tuple(_check_term(alias) for alias in value)

    @field_validator("translation")
    @classmethod
    def _translation(cls, value: str) -> str:
        _check_text(value)
        if not _CJK.search(value):
            raise ValueError(f"{value!r} 里没有中文")
        return value

    @field_validator("gloss")
    @classmethod
    def _gloss(cls, value: str) -> str:
        return _check_text(value)


class SeedLexicon:
    """已校验的词库；`find` 按 (subject_tag, lemmaKey) 查 lemma 或别名。"""

    def __init__(self, entries: tuple[SeedEntry, ...]) -> None:
        self.entries = entries
        self._index: dict[tuple[str, str], SeedEntry] = {}
        for entry in entries:
            for surface in (entry.lemma, *entry.aliases):
                self._index[(entry.subject_tag, lemma_key(surface))] = entry

    def find(self, subject_tag: str, surface: str) -> SeedEntry | None:
        return self._index.get((subject_tag, lemma_key(surface)))


def _no_duplicate_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise SeedLexiconError(f"JSON 对象里键 {key!r} 重复")
        result[key] = value
    return result


def _read_json(path: Path) -> object:
    try:
        raw = path.read_bytes()
    except OSError as exc:
        raise SeedLexiconError(f"种子词库 {path} 读不到：{exc}") from exc
    if raw.startswith(b"\xef\xbb\xbf"):
        raise SeedLexiconError(f"种子词库 {path} 带 BOM，请存为不带 BOM 的 UTF-8")
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise SeedLexiconError(f"种子词库 {path} 不是 UTF-8：{exc}") from exc
    try:
        return json.loads(text, object_pairs_hook=_no_duplicate_keys)
    except json.JSONDecodeError as exc:
        raise SeedLexiconError(f"种子词库 {path} 不是合法 JSON：{exc}") from exc
    except SeedLexiconError as exc:
        raise SeedLexiconError(f"种子词库 {path}：{exc}") from exc


def _entry_label(index: int, item: object) -> str:
    lemma = item.get("lemma") if isinstance(item, dict) else None
    return f"entries[{index}]" + (f"（lemma={lemma!r}）" if isinstance(lemma, str) else "")


def _parse_entry(index: int, item: object) -> SeedEntry:
    try:
        return SeedEntry.model_validate(item)
    except ValidationError as exc:
        problems = "；".join(
            f"{'.'.join(str(part) for part in err['loc']) or '条目'}: {err['msg']}"
            for err in exc.errors()
        )
        raise SeedLexiconError(f"{_entry_label(index, item)}：{problems}") from exc


def _check_unique(entries: list[SeedEntry]) -> None:
    """同一 subject_tag 下，lemma 和别名的 lemmaKey 两两不同（含与自己的 lemma 相同）。"""
    owners: dict[tuple[str, str], tuple[int, str]] = {}
    for index, entry in enumerate(entries):
        for position, surface in enumerate((entry.lemma, *entry.aliases)):
            slot = (entry.subject_tag, lemma_key(surface))
            if slot in owners:
                other, other_surface = owners[slot]
                kind = "lemma" if position == 0 else "别名"
                raise SeedLexiconError(
                    f"entries[{index}]（lemma={entry.lemma!r}）：{kind} {surface!r} 与 "
                    f"entries[{other}] 的 {other_surface!r} 按 lemmaKey 重复"
                )
            owners[slot] = (index, surface)


def parse_seed_lexicon(document: object) -> SeedLexicon:
    if not isinstance(document, dict):
        raise SeedLexiconError("顶层必须是 JSON 对象")
    extra = set(document) - {"version", "entries"}
    if extra:
        raise SeedLexiconError(f"顶层有未知字段：{sorted(extra)}")
    if document.get("version") != SUPPORTED_VERSION:
        raise SeedLexiconError(f"version 必须是 {SUPPORTED_VERSION}")
    items = document.get("entries")
    if not isinstance(items, list):
        raise SeedLexiconError("entries 必须是数组")
    entries = [_parse_entry(index, item) for index, item in enumerate(items)]
    _check_unique(entries)
    return SeedLexicon(tuple(entries))


def load_seed_lexicon(path: Path) -> SeedLexicon:
    document = _read_json(path)
    try:
        return parse_seed_lexicon(document)
    except SeedLexiconError as exc:
        raise SeedLexiconError(f"种子词库 {path}：{exc}") from exc


@lru_cache(maxsize=1)
def load_default_seed_lexicon() -> SeedLexicon:
    return load_seed_lexicon(DEFAULT_SEED_PATH)
