"""把契约模型导出为 JSON Schema（ADR-0003 D3）。导出结果提交在 docs/api/schemas/。

请求按校验模式导出（客户端发什么能通过），响应和流的每一行按序列化模式导出（服务端发什么）。
输出确定：键排序、两格缩进、保留中文、以换行结尾，便于 CI 逐字比较。
"""

import json
from typing import Any, Literal

from pydantic import BaseModel, TypeAdapter

from app.contract.common import ErrorResponse
from app.contract.extract import ExtractRequest, ExtractResponse
from app.contract.translate import StreamLine, TranslateRequest

Mode = Literal["validation", "serialization"]

_MODELS: dict[str, tuple[type[BaseModel], Mode]] = {
    "error-response.schema.json": (ErrorResponse, "serialization"),
    "terms-extract-request.schema.json": (ExtractRequest, "validation"),
    "terms-extract-response.schema.json": (ExtractResponse, "serialization"),
    "translate-request.schema.json": (TranslateRequest, "validation"),
}
STREAM_LINE_FILE = "translate-stream-line.schema.json"


def _dump(schema: dict[str, Any]) -> str:
    return json.dumps(schema, ensure_ascii=False, indent=2, sort_keys=True) + "\n"


def render_schemas() -> dict[str, str]:
    """文件名 → 文件内容。"""
    rendered = {
        name: _dump(model.model_json_schema(mode=mode)) for name, (model, mode) in _MODELS.items()
    }
    line_schema = TypeAdapter(StreamLine).json_schema(mode="serialization")
    line_schema["title"] = "StreamLine"
    rendered[STREAM_LINE_FILE] = _dump(line_schema)
    return dict(sorted(rendered.items()))
