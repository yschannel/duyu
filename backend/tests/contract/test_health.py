"""契约：docs/api/backend-api.md 第 1 节 GET /v1/health。"""

import pytest
from fastapi.testclient import TestClient

from app.main import create_app


def test_health_returns_ok_with_version_from_env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DUYU_GIT_SHA", "abc1234")
    client = TestClient(create_app())

    response = client.get("/v1/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": "abc1234"}


def test_health_works_without_any_configuration() -> None:
    client = TestClient(create_app())

    response = client.get("/v1/health")

    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert set(body) == {"status", "version"}
    assert body["version"] == "dev"


def test_health_needs_no_token() -> None:
    client = TestClient(create_app())

    response = client.get("/v1/health", headers={})

    assert response.status_code == 200


def test_only_v1_prefix_is_served() -> None:
    client = TestClient(create_app())

    assert client.get("/health").status_code == 404
