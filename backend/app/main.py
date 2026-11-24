"""FastAPI 应用入口。"""

from fastapi import FastAPI

from app.api import health
from app.config import Settings


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings()
    app = FastAPI(title="Duyu Ferry", version=settings.app_version)
    app.state.settings = settings
    app.include_router(health.router, prefix="/v1")
    return app


app = create_app()
