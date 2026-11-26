"""服务端缓存键（backend-api.md 第 3 节，ADR-0003 D8）。

缓存键 = sha256(供应商, model_id, 渲染后的完整 messages, 采样参数)。
四项先放进同一个 JSON 数组再序列化，数组保留了字段边界，避免字符串直接拼接时撞键。
"""

import hashlib
import json

from app.llm.types import LlmRequest


def compute_cache_key(provider: str, request: LlmRequest) -> str:
    payload = [
        provider,
        request.model_id,
        [[message.role, message.content] for message in request.messages],
        request.params.key_fields(),
    ]
    canonical = json.dumps(
        payload,
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
        allow_nan=False,
    )
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()
