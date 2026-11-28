"""应用入口：`uvicorn --factory app.main:create_app --log-config app/log_config.json`。

不在模块顶层创建应用：导入本模块不读取配置，配置错误在启动时才报出。
日志配置由 uvicorn 的 `--log-config` 加载（见 `app/log_config.json` 与 backend/README.md）。
"""

from fastapi import FastAPI

from app.api import health, terms, translate
from app.api.errors import install_error_handlers
from app.config import Settings
from app.mock.extractor import MockTermExtractor
from app.mock.translator import MockTranslator
from app.services.types import TermExtractor, Translator

API_PREFIX = "/v1"


def create_app(
    settings: Settings | None = None,
    *,
    term_extractor: TermExtractor | None = None,
    translator: Translator | None = None,
) -> FastAPI:
    """`term_extractor` / `translator` 不传时用 mock（T-06）；T-09 接入经网关的真实实现。"""
    settings = settings or Settings()
    app = FastAPI(title="渡语 Ferry 后端", version=settings.git_sha)
    app.state.settings = settings
    app.state.term_extractor = term_extractor or MockTermExtractor()
    app.state.translator = translator or MockTranslator()
    install_error_handlers(app)
    app.include_router(health.router, prefix=API_PREFIX)
    app.include_router(terms.router, prefix=API_PREFIX)
    app.include_router(translate.router, prefix=API_PREFIX)
    return app
