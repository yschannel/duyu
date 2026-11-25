"""应用入口：`uvicorn app.main:app`。"""

from fastapi import FastAPI

from app.api import health
from app.config import Settings

API_PREFIX = "/v1"


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings()
    app = FastAPI(title="渡语 Ferry 后端", version=settings.git_sha)
    app.state.settings = settings
    app.include_router(health.router, prefix=API_PREFIX)
    return app


app = create_app()
