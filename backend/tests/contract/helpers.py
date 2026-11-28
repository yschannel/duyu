"""契约测试共用：黄金样例的读取、带令牌的测试客户端、独立于实现的 UTF-16 切片。"""

import json
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.main import create_app
from app.services.types import TermExtractor, Translator

REPO_ROOT = Path(__file__).resolve().parents[3]
FIXTURES = REPO_ROOT / "docs" / "api" / "fixtures"
SCHEMAS = REPO_ROOT / "docs" / "api" / "schemas"
TOKEN = "test-token-1"
AUTH = {"X-Duyu-Token": TOKEN}


def load_json(relative: str) -> dict[str, Any]:
    return json.loads((FIXTURES / relative).read_text(encoding="utf-8"))


def load_ndjson(relative: str) -> list[dict[str, Any]]:
    text = (FIXTURES / relative).read_text(encoding="utf-8")
    return [json.loads(line) for line in text.splitlines() if line.strip()]


def make_client(
    monkeypatch: pytest.MonkeyPatch,
    *,
    tokens: str = TOKEN,
    term_extractor: TermExtractor | None = None,
    translator: Translator | None = None,
) -> TestClient:
    monkeypatch.setenv("DUYU_BETA_TOKENS", tokens)
    app = create_app(term_extractor=term_extractor, translator=translator)
    return TestClient(app, raise_server_exceptions=False)


def utf16_slice(text: str, start: int, end: int) -> str:
    """按 UTF-16 码元切片，不经过 app.text.offsets，用来独立核对样例里的偏移。"""
    units = text.encode("utf-16-le")
    return units[start * 2 : end * 2].decode("utf-16-le")


def utf16_len(text: str) -> int:
    return len(text.encode("utf-16-le")) // 2
