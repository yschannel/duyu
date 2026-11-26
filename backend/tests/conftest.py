"""测试共用的夹具：把影响配置的环境变量清干净，避免本机环境串进测试。"""

from collections.abc import Iterator
from pathlib import Path

import pytest

CONFIG_ENV_VARS = (
    "DEEPSEEK_API_KEY",
    "LLM_DEFAULT_MODEL",
    "DUYU_BETA_TOKENS",
    "WEEKLY_TOKEN_LIMIT",
    "DUYU_GIT_SHA",
    "DEEPSEEK_BASE_URL",
    "LLM_TIMEOUT_SECONDS",
    "LLM_MAX_RETRIES",
    "LLM_CACHE_MAX_ENTRIES",
)


@pytest.fixture(autouse=True)
def clean_env(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> Iterator[None]:
    for name in CONFIG_ENV_VARS:
        monkeypatch.delenv(name, raising=False)
    # 在空目录里跑，确保即使仓库里有 .env 也不会被读到
    monkeypatch.chdir(tmp_path)
    yield
