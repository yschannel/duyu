"""应用入口：`uvicorn --factory app.main:create_app --log-config app/log_config.json`。

不在模块顶层创建应用：导入本模块不读取配置，配置错误在启动时才报出。
日志配置由 uvicorn 的 `--log-config` 加载（见 `app/log_config.json` 与 backend/README.md）。
"""

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI

from app.api import health, terms, translate
from app.api.errors import install_error_handlers
from app.config import Settings
from app.llm.gateway import LlmGateway, create_gateway
from app.mock.extractor import MockTermExtractor
from app.mock.translator import MockTranslator
from app.services.types import TermExtractor, Translator
from app.translate.llm_translator import LlmTranslator
from app.translate.prompt import load_template

API_PREFIX = "/v1"
TRANSLATE_PROMPT_VERSION = "translate.v1"

logger = logging.getLogger("duyu.app")


def _default_translator(settings: Settings) -> tuple[Translator, LlmGateway | None]:
    """配置了 DEEPSEEK_API_KEY 时用经网关的真实实现（T-09），否则用 mock（T-06）。"""
    if not settings.deepseek_api_key.get_secret_value():
        logger.warning("未配置 DEEPSEEK_API_KEY：/v1/translate 使用 mock 实现")
        return MockTranslator(), None
    if not settings.llm_default_model:
        raise RuntimeError("配置了 DEEPSEEK_API_KEY，但没有配置 LLM_DEFAULT_MODEL")
    gateway = create_gateway(settings)
    translator = LlmTranslator(
        gateway,
        model_id=settings.llm_default_model,
        template=load_template(TRANSLATE_PROMPT_VERSION),
    )
    return translator, gateway


def create_app(
    settings: Settings | None = None,
    *,
    term_extractor: TermExtractor | None = None,
    translator: Translator | None = None,
) -> FastAPI:
    """`translator` 不传时按配置选择（见 `_default_translator`）；抽取仍用 mock（T-14）。"""
    settings = settings or Settings()
    gateway: LlmGateway | None = None
    if translator is None:
        translator, gateway = _default_translator(settings)

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        try:
            yield
        finally:
            # 异常退出时也要关掉网关的 HTTP 客户端
            if gateway is not None:
                await gateway.aclose()

    app = FastAPI(title="渡语 Ferry 后端", version=settings.git_sha, lifespan=lifespan)
    app.state.settings = settings
    app.state.term_extractor = term_extractor or MockTermExtractor()
    app.state.translator = translator
    install_error_handlers(app)
    app.include_router(health.router, prefix=API_PREFIX)
    app.include_router(terms.router, prefix=API_PREFIX)
    app.include_router(translate.router, prefix=API_PREFIX)
    return app
