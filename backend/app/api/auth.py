"""内测令牌鉴权（backend-api.md 第 0 节）：请求头 `X-Duyu-Token`，取值在 `DUYU_BETA_TOKENS` 里。

- 没有配置任何令牌时拒绝所有请求（默认拒绝）；
- 在读取和解析请求体**之前**检查：FastAPI 的依赖要等请求体解析完才执行，JSON 语法错误或
  解码失败会先变成 400。所以这里换成路由类，在 FastAPI 的路由处理函数之前检查令牌，
  没有令牌的请求无论请求体是什么都得到 401。
"""

import hmac
from collections.abc import Awaitable, Callable

from fastapi import Request, Response, Security
from fastapi.routing import APIRoute
from fastapi.security import APIKeyHeader

from app.api.errors import ApiError
from app.config import Settings
from app.contract.common import ErrorCode

TOKEN_HEADER = "X-Duyu-Token"

# 只用于在 OpenAPI 里声明令牌头（auto_error=False：不在这里校验）；
# 真正的校验在 TokenProtectedRoute，它在解析请求体之前执行。受保护的路由用 TOKEN_SECURITY 作为依赖。
_token_scheme = APIKeyHeader(
    name=TOKEN_HEADER, auto_error=False, description="内测令牌（backend-api.md 第 0 节）"
)
TOKEN_SECURITY = [Security(_token_scheme)]


def require_token(request: Request) -> None:
    settings: Settings = request.app.state.settings
    presented = request.headers.get(TOKEN_HEADER, "").encode()
    valid = bool(presented) and any(
        hmac.compare_digest(presented, token.encode()) for token in settings.beta_tokens
    )
    if not valid:
        raise ApiError(ErrorCode.UNAUTHORIZED)


class TokenProtectedRoute(APIRoute):
    def get_route_handler(self) -> Callable[[Request], Awaitable[Response]]:
        handle = super().get_route_handler()

        async def checked(request: Request) -> Response:
            require_token(request)
            return await handle(request)

        return checked
