"""GET /v1/health：契约见 docs/api/backend-api.md 第 1 节。"""

import pytest
from fastapi.testclient import TestClient

from app.main import create_app


def make_client(monkeypatch: pytest.MonkeyPatch, version: str | None) -> TestClient:
    if version is None:
        monkeypatch.delenv("APP_VERSION", raising=False)
    else:
        monkeypatch.setenv("APP_VERSION", version)
    return TestClient(create_app())


@pytest.mark.parametrize(
    ("env_version", "expected_version"),
    [
        ("3f9c2ab", "3f9c2ab"),  # 构建时注入的 git sha
        ("v0.1.0-rc1", "v0.1.0-rc1"),
        (None, "dev"),  # 未设置时的默认值
    ],
)
def test_health_returns_ok_and_version_from_env(
    monkeypatch, env_version, expected_version
):
    client = make_client(monkeypatch, env_version)

    response = client.get("/v1/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": expected_version}


def test_health_needs_no_token(monkeypatch):
    """健康探测（Docker、负载均衡）拿不到内测令牌，health 必须免鉴权。"""
    client = make_client(monkeypatch, "abc")

    response = client.get("/v1/health", headers={})

    assert response.status_code == 200


def test_health_is_only_under_v1_prefix(monkeypatch):
    client = make_client(monkeypatch, "abc")

    assert client.get("/health").status_code == 404
