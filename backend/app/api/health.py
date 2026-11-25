"""GET /v1/health，契约见 docs/api/backend-api.md 第 1 节。"""

from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from app.config import Settings

router = APIRouter()


class HealthResponse(BaseModel):
    status: Literal["ok"]
    version: str


def get_settings(request: Request) -> Settings:
    return request.app.state.settings


@router.get("/health", response_model=HealthResponse)
def health(settings: Annotated[Settings, Depends(get_settings)]) -> HealthResponse:
    return HealthResponse(status="ok", version=settings.git_sha)
