"""重试策略与 Retry-After 解析。"""

from dataclasses import dataclass
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime

MAX_RETRY_AFTER_SECONDS = 86_400.0
"""Retry-After 的封顶值（一天）：再大也按一天算，保证传给接口层的总是有限值。"""


@dataclass(frozen=True, slots=True)
class RetryPolicy:
    """`max_attempts` 是总尝试次数（含第一次），429 与其他可重试错误共用这个上限。

    `max_delay` 同时是单次等待的上限：429 要求等得更久时直接失败，不提前重试。
    """

    max_attempts: int = 3
    base_delay: float = 1.0
    max_delay: float = 30.0

    def __post_init__(self) -> None:
        if self.max_attempts < 1:
            raise ValueError("max_attempts 必须 ≥ 1")

    def backoff(self, attempt: int) -> float:
        """第 `attempt` 次失败后的指数退避秒数（attempt 从 1 开始）。"""
        return min(self.base_delay * 2 ** (attempt - 1), self.max_delay)


def parse_retry_after(value: str | None, now: datetime) -> float | None:
    """解析 Retry-After：秒数或 HTTP 日期。无法解析时返回 None。

    HTTP 日期按 RFC 9110 一律是 GMT；asctime 格式解析出来不带时区，按 UTC 处理。
    """
    if value is None:
        return None
    value = value.strip()
    if value.isascii() and value.isdigit():
        # 先去掉前导零、按有效位数封顶，避免超长数字转成 inf 或触发 int 位数上限
        significant = value.lstrip("0") or "0"
        if len(significant) > len(str(int(MAX_RETRY_AFTER_SECONDS))):
            return MAX_RETRY_AFTER_SECONDS
        return min(float(significant), MAX_RETRY_AFTER_SECONDS)
    try:
        when = parsedate_to_datetime(value)
    except (TypeError, ValueError, OverflowError):
        return None
    if when.tzinfo is None:
        when = when.replace(tzinfo=UTC)
    return min(max((when - now).total_seconds(), 0.0), MAX_RETRY_AFTER_SECONDS)
