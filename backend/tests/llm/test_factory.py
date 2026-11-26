"""按配置组装网关。"""

import asyncio

import pytest

from app.config import Settings
from app.llm.gateway import create_gateway


def test_missing_api_key_is_rejected() -> None:
    with pytest.raises(RuntimeError, match="DEEPSEEK_API_KEY"):
        create_gateway(Settings())


def test_gateway_uses_settings(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEEPSEEK_API_KEY", "sk-test")
    monkeypatch.setenv("LLM_MAX_RETRIES", "4")
    monkeypatch.setenv("LLM_TIMEOUT_SECONDS", "9")

    gateway = create_gateway(Settings())

    assert gateway.provider_name == "deepseek"
    assert gateway.retry.max_attempts == 5
    assert gateway.timeout_seconds == 9.0
    asyncio.run(gateway.aclose())
