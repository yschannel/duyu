"""网关错误。

- `LlmError`：最终错误，`code` 对应 backend-api.md 第 0 节的错误码，业务代码据此映射响应。
- `RateLimitedError`、`TransientError`：适配器内部信号，由网关决定是否重试，不会传出网关。

所有消息都不得包含用户原文、模型输出或密钥。
"""

from enum import StrEnum


class LlmErrorCode(StrEnum):
    BAD_REQUEST = "BAD_REQUEST"
    RATE_LIMITED = "RATE_LIMITED"
    CONTENT_BLOCKED = "CONTENT_BLOCKED"
    UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE"


class LlmError(Exception):
    """`retry_after` 只在 RATE_LIMITED 时可能有值：上游最后一次给出的等待秒数，
    供接口层（T-06）回给客户端 `Retry-After`。"""

    def __init__(
        self, code: LlmErrorCode, message: str, *, retry_after: float | None = None
    ) -> None:
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.retry_after = retry_after


class RateLimitedError(Exception):
    """上游返回 429。`retry_after` 为秒数，上游没给或无法解析时为 None。"""

    def __init__(self, retry_after: float | None) -> None:
        super().__init__(f"rate limited, retry_after={retry_after}")
        self.retry_after = retry_after


class TransientError(Exception):
    """可重试的上游错误：5xx、超时、连接失败。"""
