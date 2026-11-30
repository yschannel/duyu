"""只给 `test_translate_uvicorn.py` 用的应用工厂：真实应用 + 一个可控的意外异常。

uvicorn 子进程用 `--factory tests.fault_app:create_app` 启动，其余配置（网关、提示词、
日志配置）与线上一致；段落 ID 为 `boom` 时翻译实现抛出带原文标记的 RuntimeError，
用来验证流中意外异常只影响该段、日志里没有原文。
"""

from fastapi import FastAPI

from app.contract.common import CourseContext
from app.main import create_app as create_real_app
from app.services.types import SegmentTranslation, TranslateInput, Translator

BOOM_SEGMENT = "boom"


class _FaultyTranslator:
    def __init__(self, inner: Translator) -> None:
        self._inner = inner

    async def translate(
        self, course: CourseContext, target_lang: str, segment: TranslateInput
    ) -> SegmentTranslation:
        if segment.id == BOOM_SEGMENT:
            raise RuntimeError(f"unexpected failure with source {segment.text}")
        return await self._inner.translate(course, target_lang, segment)


def create_app() -> FastAPI:
    app = create_real_app()
    app.state.translator = _FaultyTranslator(app.state.translator)
    return app
