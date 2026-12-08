"""应用入口：`uvicorn --factory app.main:create_app --log-config app/log_config.json`。

不在模块顶层创建应用：导入本模块不读取配置，配置错误在启动时才报出。
日志配置由 uvicorn 的 `--log-config` 加载（见 `app/log_config.json` 与 backend/README.md）。
"""

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI

from app.api import health, terms, translate
from app.api.errors import install_error_handlers
from app.config import Settings
from app.llm.gateway import LlmGateway, create_gateway
from app.mock.extractor import MockTermExtractor
from app.mock.translator import MockTranslator
from app.services.types import TermExtractor, Translator
from app.terms.extractor import LlmTermExtractor
from app.terms.seed import (
    MIN_DEFAULT_ENTRIES,
    SeedLexicon,
    load_default_seed_lexicon,
    load_seed_lexicon,
)
from app.translate.llm_translator import LlmTranslator
from app.translate.prompt import load_template

API_PREFIX = "/v1"
TRANSLATE_PROMPT_VERSION = "translate.v1"
EXTRACT_PROMPT_VERSION = "extract.v1"

logger = logging.getLogger("duyu.app")


def _gateway(settings: Settings) -> LlmGateway | None:
    """配置了 DEEPSEEK_API_KEY 时建网关（T-09），否则返回 None，翻译和抽取都用 mock（T-06）。"""
    if not settings.deepseek_api_key.get_secret_value():
        logger.warning("未配置 DEEPSEEK_API_KEY：/v1/translate 与 /v1/terms/extract 使用 mock 实现")
        return None
    if not settings.llm_default_model:
        raise RuntimeError("配置了 DEEPSEEK_API_KEY，但没有配置 LLM_DEFAULT_MODEL")
    return create_gateway(settings)


def _load_lexicon(seed_path: Path | None) -> SeedLexicon:
    """不论是否配置密钥都加载：词库坏了（或少于下限）应用直接启动失败（T-13 转入）。"""
    if seed_path is None:
        return load_default_seed_lexicon()
    return load_seed_lexicon(seed_path, min_entries=MIN_DEFAULT_ENTRIES)


def create_app(
    settings: Settings | None = None,
    *,
    term_extractor: TermExtractor | None = None,
    translator: Translator | None = None,
    seed_path: Path | None = None,
) -> FastAPI:
    """没传入的实现按配置选择：配置了密钥用经网关的真实实现，否则用 mock。"""
    settings = settings or Settings()
    lexicon = _load_lexicon(seed_path)
    gateway: LlmGateway | None = None
    if translator is None or term_extractor is None:
        gateway = _gateway(settings)
    if translator is None:
        translator = (
            MockTranslator()
            if gateway is None
            else LlmTranslator(
                gateway,
                model_id=settings.llm_default_model,
                template=load_template(TRANSLATE_PROMPT_VERSION),
            )
        )
    if term_extractor is None:
        term_extractor = (
            MockTermExtractor()
            if gateway is None
            else LlmTermExtractor(
                gateway,
                lexicon=lexicon,
                model_id=settings.llm_default_model,
                template=load_template(EXTRACT_PROMPT_VERSION),
            )
        )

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
    app.state.seed_lexicon = lexicon
    app.state.term_extractor = term_extractor
    app.state.translator = translator
    install_error_handlers(app)
    app.include_router(health.router, prefix=API_PREFIX)
    app.include_router(terms.router, prefix=API_PREFIX)
    app.include_router(translate.router, prefix=API_PREFIX)
    return app
