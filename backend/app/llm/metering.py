"""token 计量：只统计真正打到上游的调用，缓存命中不计。进程内累计，重启清零。

服务端每周限额（backend-api.md 第 6 节）不在这里实现，只提供数据。
"""

from app.llm.types import ZERO_USAGE, Usage


class TokenMeter:
    def __init__(self) -> None:
        self._by_model: dict[tuple[str, str], Usage] = {}

    def record(self, provider: str, model_id: str, usage: Usage) -> None:
        key = (provider, model_id)
        self._by_model[key] = self._by_model.get(key, ZERO_USAGE) + usage

    @property
    def total(self) -> Usage:
        return sum(self._by_model.values(), ZERO_USAGE)

    def by_model(self) -> dict[tuple[str, str], Usage]:
        return dict(self._by_model)
