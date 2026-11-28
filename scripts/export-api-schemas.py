"""把后端契约模型导出到 docs/api/schemas/（ADR-0003 D3）。

用法（在 backend/ 下运行，用后端的虚拟环境）：
    uv run python ../scripts/export-api-schemas.py           # 重新导出并写入
    uv run python ../scripts/export-api-schemas.py --check   # 只比较；不一致退出码 1（CI 用）
"""

import argparse
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
BACKEND_DIR = REPO_ROOT / "backend"
SCHEMA_DIR = REPO_ROOT / "docs" / "api" / "schemas"

sys.path.insert(0, str(BACKEND_DIR))

from app.contract.export import render_schemas  # noqa: E402


def check(rendered: dict[str, str]) -> int:
    committed = {p.name: p.read_text(encoding="utf-8") for p in SCHEMA_DIR.glob("*.json")}
    problems = [f"缺少 {n}" for n in sorted(set(rendered) - set(committed))]
    problems += [f"多余 {n}" for n in sorted(set(committed) - set(rendered))]
    problems += [
        f"过期 {n}" for n in sorted(rendered) if committed.get(n, rendered[n]) != rendered[n]
    ]
    for line in problems:
        print(f"docs/api/schemas/: {line}", file=sys.stderr)
    if problems:
        print(
            "请运行 cd backend && uv run python ../scripts/export-api-schemas.py 并提交结果",
            file=sys.stderr,
        )
        return 1
    print(f"docs/api/schemas/ 与模型一致（{len(rendered)} 个文件）")
    return 0


def write(rendered: dict[str, str]) -> int:
    SCHEMA_DIR.mkdir(parents=True, exist_ok=True)
    for stale in SCHEMA_DIR.glob("*.json"):
        if stale.name not in rendered:
            stale.unlink()
    for name, content in rendered.items():
        (SCHEMA_DIR / name).write_text(content, encoding="utf-8", newline="\n")
    print(f"已写入 {len(rendered)} 个文件到 docs/api/schemas/")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="只比较，不写入")
    args = parser.parse_args()
    rendered = render_schemas()
    return check(rendered) if args.check else write(rendered)


if __name__ == "__main__":
    sys.exit(main())
