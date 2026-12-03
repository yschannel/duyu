"""OpenAPI 声明令牌头（T-12，第 1 周转入）。

受保护的接口带 `X-Duyu-Token` 的 security，health 不带。
"""

from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.main import create_app

PROTECTED = ["/v1/translate", "/v1/terms/extract"]


@pytest.fixture
def openapi() -> dict[str, Any]:
    return TestClient(create_app()).get("/openapi.json").json()


def test_security_scheme_is_the_token_header(openapi: dict[str, Any]) -> None:
    schemes = openapi["components"]["securitySchemes"]
    assert list(schemes.values()) == [
        {
            "type": "apiKey",
            "in": "header",
            "name": "X-Duyu-Token",
            "description": "内测令牌（backend-api.md 第 0 节）",
        }
    ]


@pytest.mark.parametrize("path", PROTECTED)
def test_protected_paths_declare_token_security(openapi: dict[str, Any], path: str) -> None:
    scheme_name = next(iter(openapi["components"]["securitySchemes"]))
    assert openapi["paths"][path]["post"]["security"] == [{scheme_name: []}]


def test_health_does_not_declare_security(openapi: dict[str, Any]) -> None:
    assert "security" not in openapi["paths"]["/v1/health"]["get"]


@pytest.mark.parametrize("path", PROTECTED)
def test_declaration_does_not_replace_enforcement(path: str) -> None:
    """声明只是文档：没有令牌时仍由 TokenProtectedRoute 在解析请求体前返回 401。"""
    response = TestClient(create_app()).post(path, content=b"not json")
    assert response.status_code == 401
    assert response.json()["error"]["code"] == "UNAUTHORIZED"
