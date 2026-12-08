"""应用入口：导入模块不读取配置，配置错误在创建应用时才暴露。"""

import os
import subprocess
import sys
from pathlib import Path

import pytest

from app.main import create_app

BACKEND_DIR = Path(__file__).resolve().parent.parent


def test_importing_main_does_not_read_configuration() -> None:
    env = {**os.environ, "WEEKLY_TOKEN_LIMIT": "not-a-number"}

    result = subprocess.run(
        [sys.executable, "-c", "import app.main"],
        cwd=BACKEND_DIR,
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )

    assert result.returncode == 0, result.stderr


def test_invalid_configuration_fails_when_app_is_created(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("WEEKLY_TOKEN_LIMIT", "not-a-number")

    with pytest.raises(ValueError):
        create_app()


class _ClosingGateway:
    def __init__(self) -> None:
        self.closed = False

    async def aclose(self) -> None:
        self.closed = True


def test_without_api_key_translate_uses_mock() -> None:
    from app.mock.translator import MockTranslator

    assert isinstance(create_app().state.translator, MockTranslator)


def test_with_api_key_translate_uses_gateway(monkeypatch: pytest.MonkeyPatch) -> None:
    from fastapi.testclient import TestClient

    import app.main as main_module
    from app.translate.llm_translator import LlmTranslator

    gateway = _ClosingGateway()
    monkeypatch.setattr(main_module, "create_gateway", lambda settings: gateway)
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-not-a-real-key")
    monkeypatch.setenv("LLM_DEFAULT_MODEL", "deepseek-flash")
    app = create_app()
    translator = app.state.translator
    assert isinstance(translator, LlmTranslator)
    assert translator.prompt_version == "translate.v1"
    with TestClient(app):
        assert gateway.closed is False
    assert gateway.closed is True, "应用关闭时要关掉网关的 HTTP 客户端"


def test_api_key_without_model_fails_at_startup(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-not-a-real-key")
    with pytest.raises(RuntimeError, match="LLM_DEFAULT_MODEL"):
        create_app()


def test_gateway_closed_when_lifespan_exits_with_error(monkeypatch: pytest.MonkeyPatch) -> None:
    import asyncio

    import app.main as main_module

    gateway = _ClosingGateway()
    monkeypatch.setattr(main_module, "create_gateway", lambda settings: gateway)
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-not-a-real-key")
    monkeypatch.setenv("LLM_DEFAULT_MODEL", "deepseek-flash")
    app = create_app()

    async def run() -> None:
        async with app.router.lifespan_context(app):
            raise RuntimeError("服务运行中出错")

    with pytest.raises(RuntimeError):
        asyncio.run(run())
    assert gateway.closed is True


def test_seed_lexicon_is_loaded_at_startup() -> None:
    from app.terms.seed import MIN_DEFAULT_ENTRIES

    assert len(create_app().state.seed_lexicon.entries) >= MIN_DEFAULT_ENTRIES


def test_corrupt_seed_lexicon_fails_at_startup(tmp_path: Path) -> None:
    from app.terms.seed import SeedLexiconError

    broken = tmp_path / "seed.json"
    broken.write_text('{"version": 1, "entries": [', encoding="utf-8")
    with pytest.raises(SeedLexiconError, match=r"seed.json"):
        create_app(seed_path=broken)


def test_too_small_seed_lexicon_fails_at_startup(tmp_path: Path) -> None:
    from app.terms.seed import SeedLexiconError

    tiny = tmp_path / "seed.json"
    tiny.write_text('{"version": 1, "entries": []}', encoding="utf-8")
    with pytest.raises(SeedLexiconError, match="少于"):
        create_app(seed_path=tiny)


def test_without_api_key_extract_uses_mock() -> None:
    from app.mock.extractor import MockTermExtractor

    assert isinstance(create_app().state.term_extractor, MockTermExtractor)


def test_with_api_key_extract_uses_gateway(monkeypatch: pytest.MonkeyPatch) -> None:
    import app.main as main_module
    from app.terms.extractor import LlmTermExtractor

    gateway = _ClosingGateway()
    monkeypatch.setattr(main_module, "create_gateway", lambda settings: gateway)
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-not-a-real-key")
    monkeypatch.setenv("LLM_DEFAULT_MODEL", "deepseek-flash")
    extractor = create_app().state.term_extractor
    assert isinstance(extractor, LlmTermExtractor)
    assert extractor.prompt_version == "extract.v1"
