"""POST /v1/translate（NDJSON 流），契约见 docs/api/backend-api.md 第 3 节。

鉴权和请求校验（含绑定偏移）在开始输出之前完成，失败时返回普通的错误响应。之后每段单独
调用一次翻译实现，按请求顺序每完成一段输出一行；某段抛 `LlmError` 时输出 `segment_error`，
抛出其他意外异常时输出 `UPSTREAM_UNAVAILABLE` 的 `segment_error`，其余段落继续；最后输出 `done`。
"""

import logging
from collections.abc import AsyncIterator
from typing import Annotated

from fastapi import APIRouter, Depends, Request
from fastapi.responses import StreamingResponse

from app.api.auth import TOKEN_SECURITY, TokenProtectedRoute
from app.api.boundary import segment_line, translate_input
from app.contract.common import CourseContext, ErrorCode
from app.contract.translate import (
    DoneLine,
    SegmentErrorLine,
    TranslateRequest,
    Usage,
)
from app.llm.errors import LlmError
from app.services.types import TranslateInput, Translator

logger = logging.getLogger("duyu.api")
router = APIRouter(route_class=TokenProtectedRoute, dependencies=TOKEN_SECURITY)

NDJSON = "application/x-ndjson"


def get_translator(request: Request) -> Translator:
    return request.app.state.translator


def _error_line(segment_id: str, code: ErrorCode) -> str:
    line = SegmentErrorLine(type="segment_error", segment_id=segment_id, code=code)
    return line.model_dump_json() + "\n"


async def _lines(
    translator: Translator, course: CourseContext, target_lang: str, inputs: list[TranslateInput]
) -> AsyncIterator[str]:
    input_tokens = output_tokens = cached = 0
    for segment in inputs:
        try:
            result = await translator.translate(course, target_lang, segment)
        except LlmError as exc:
            yield _error_line(segment.id, ErrorCode(exc.code.value))
            continue
        except Exception as exc:
            # 流已经开始，不能再改状态码；只影响这一段。异常消息和堆栈可能带原文，
            # 日志只记段落 ID 和异常类型（backend/AGENTS.md）。
            logger.error("translate_unexpected segment=%s error=%s", segment.id, type(exc).__name__)
            yield _error_line(segment.id, ErrorCode.UPSTREAM_UNAVAILABLE)
            continue
        input_tokens += result.input_tokens
        output_tokens += result.output_tokens
        cached += int(result.cached)
        yield segment_line(segment, result).model_dump_json() + "\n"
    usage = Usage(input_tokens=input_tokens, output_tokens=output_tokens)
    yield DoneLine(type="done", usage=usage, cached_segments=cached).model_dump_json() + "\n"


@router.post("/translate", response_class=StreamingResponse)
async def translate(
    body: TranslateRequest,
    translator: Annotated[Translator, Depends(get_translator)],
) -> StreamingResponse:
    inputs = [translate_input(segment) for segment in body.segments]
    lines = _lines(translator, body.course, body.target_lang, inputs)
    return StreamingResponse(lines, media_type=NDJSON)
