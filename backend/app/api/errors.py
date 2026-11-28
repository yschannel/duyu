"""错误响应（backend-api.md 第 0 节）：形状 `{"error": {"code", "message"}}`，状态码按错误码。

- 响应里的 message 是按错误码固定的文案：不回显请求内容，也不转发网关或上游的说明文字；
- 请求校验失败（含 JSON 解析失败）一律 400 BAD_REQUEST，不用 FastAPI 默认的 422（它会回显输入，
  而且 422 在本契约里是 CONTENT_BLOCKED）；请求体解码失败（如不是 UTF-8）时 FastAPI 抛的是
  `HTTPException(400)`，同样改成本契约的 BAD_REQUEST；其他 HTTP 异常（404、405 等）保持框架默认；
- 网关最终错误 `LlmError` 携带的 `retry_after` 以 `Retry-After` 头（整数秒，向上取整）回给客户端。
"""

import math

from fastapi import FastAPI, Request
from fastapi.exception_handlers import http_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, Response
from starlette.exceptions import HTTPException as StarletteHTTPException

from app.contract.common import ErrorBody, ErrorCode, ErrorResponse
from app.llm.errors import LlmError

STATUS: dict[ErrorCode, int] = {
    ErrorCode.BAD_REQUEST: 400,
    ErrorCode.UNAUTHORIZED: 401,
    ErrorCode.RATE_LIMITED: 429,
    ErrorCode.CONTENT_BLOCKED: 422,
    ErrorCode.UPSTREAM_UNAVAILABLE: 503,
}
MESSAGES: dict[ErrorCode, str] = {
    ErrorCode.BAD_REQUEST: "请求不符合接口契约",
    ErrorCode.UNAUTHORIZED: "内测令牌无效",
    ErrorCode.RATE_LIMITED: "请求过于频繁，请稍后重试",
    ErrorCode.CONTENT_BLOCKED: "无法处理该内容",
    ErrorCode.UPSTREAM_UNAVAILABLE: "模型服务暂时不可用",
}


class ApiError(Exception):
    """接口层自己判定的错误（鉴权失败、请求里的偏移不合法等）。"""

    def __init__(self, code: ErrorCode, *, retry_after: float | None = None) -> None:
        super().__init__(code)
        self.code = code
        self.retry_after = retry_after


def error_response(code: ErrorCode, retry_after: float | None = None) -> JSONResponse:
    body = ErrorResponse(error=ErrorBody(code=code, message=MESSAGES[code]))
    headers = {}
    if code is ErrorCode.RATE_LIMITED and retry_after is not None:
        headers["Retry-After"] = str(max(0, math.ceil(retry_after)))
    return JSONResponse(body.model_dump(mode="json"), status_code=STATUS[code], headers=headers)


async def _on_validation_error(request: Request, exc: Exception) -> JSONResponse:
    return error_response(ErrorCode.BAD_REQUEST)


async def _on_http_exception(request: Request, exc: Exception) -> Response:
    assert isinstance(exc, StarletteHTTPException)
    if exc.status_code == STATUS[ErrorCode.BAD_REQUEST]:
        return error_response(ErrorCode.BAD_REQUEST)
    return await http_exception_handler(request, exc)


async def _on_api_error(request: Request, exc: Exception) -> JSONResponse:
    assert isinstance(exc, ApiError)
    return error_response(exc.code, exc.retry_after)


async def _on_llm_error(request: Request, exc: Exception) -> JSONResponse:
    assert isinstance(exc, LlmError)
    return error_response(ErrorCode(exc.code.value), exc.retry_after)


def install_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(RequestValidationError, _on_validation_error)
    app.add_exception_handler(StarletteHTTPException, _on_http_exception)
    app.add_exception_handler(ApiError, _on_api_error)
    app.add_exception_handler(LlmError, _on_llm_error)
