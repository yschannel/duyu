"""配置只从环境变量读取。"""

import pytest

from app.config import Settings


def test_settings_read_from_environment(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setenv("APP_VERSION", "from-env")

    assert Settings().app_version == "from-env"


def test_settings_ignore_dotenv_files(monkeypatch, tmp_path):
    """不偷偷读 .env 文件：本地和容器里的行为必须一致，都由环境变量决定。"""
    (tmp_path / ".env").write_text("APP_VERSION=from-dotenv\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    monkeypatch.delenv("APP_VERSION", raising=False)

    assert Settings().app_version == "dev"
