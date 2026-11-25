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
