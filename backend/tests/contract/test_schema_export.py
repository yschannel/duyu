"""docs/api/schemas/ 必须等于从 Pydantic 模型重新导出的结果（ADR-0003 D3）。

不一致时运行 `cd backend && uv run python ../scripts/export-api-schemas.py` 重新导出并提交。
"""

import json

from app.contract.export import render_schemas
from tests.contract.helpers import SCHEMAS


def test_committed_schemas_match_the_models() -> None:
    rendered = render_schemas()
    committed = {p.name: p.read_text(encoding="utf-8") for p in SCHEMAS.glob("*.json")}

    assert set(committed) == set(rendered)
    for name, content in rendered.items():
        assert committed[name] == content, f"{name} 与模型导出结果不一致"


def test_every_schema_is_a_json_object_with_a_title() -> None:
    for name, content in render_schemas().items():
        schema = json.loads(content)
        assert schema.get("title") or schema.get("oneOf"), name
