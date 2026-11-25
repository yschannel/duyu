"""配置只从环境变量读取。"""

from pathlib import Path

import pytest

from app.config import Settings


def test_defaults_when_env_is_empty() -> None:
    settings = Settings()

    assert settings.deepseek_api_key.get_secret_value() == ""
    assert settings.llm_default_model == ""
    assert settings.beta_tokens == []
    assert settings.weekly_token_limit == 400_000
    assert settings.git_sha == "dev"


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("token1,token2", ["token1", "token2"]),
        (" token1 , token2 ,", ["token1", "token2"]),
        ("single", ["single"]),
        ("", []),
    ],
)
def test_beta_tokens_are_comma_separated(
    monkeypatch: pytest.MonkeyPatch, raw: str, expected: list[str]
) -> None:
    monkeypatch.setenv("DUYU_BETA_TOKENS", raw)

    assert Settings().beta_tokens == expected


def test_values_are_read_from_env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-key")
    monkeypatch.setenv("LLM_DEFAULT_MODEL", "test-model")
    monkeypatch.setenv("WEEKLY_TOKEN_LIMIT", "1000")
    monkeypatch.setenv("DUYU_GIT_SHA", "deadbee")

    settings = Settings()

    assert settings.deepseek_api_key.get_secret_value() == "test-key"
    assert settings.llm_default_model == "test-model"
    assert settings.weekly_token_limit == 1000
    assert settings.git_sha == "deadbee"


def test_api_key_is_not_shown_in_repr(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-key")

    assert "test-key" not in repr(Settings())


def test_dotenv_file_is_ignored(tmp_path: Path) -> None:
    # conftest 已把当前目录切到 tmp_path
    (tmp_path / ".env").write_text("DUYU_GIT_SHA=from-dotenv\nWEEKLY_TOKEN_LIMIT=1\n")

    settings = Settings()

    assert settings.git_sha == "dev"
    assert settings.weekly_token_limit == 400_000


def test_invalid_token_limit_is_rejected(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("WEEKLY_TOKEN_LIMIT", "not-a-number")

    with pytest.raises(ValueError):
        Settings()


@pytest.mark.parametrize("raw", ["", "   "])
def test_blank_git_sha_falls_back_to_dev(monkeypatch: pytest.MonkeyPatch, raw: str) -> None:
    monkeypatch.setenv("DUYU_GIT_SHA", raw)

    assert Settings().git_sha == "dev"
