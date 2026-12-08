"""术语抽取评测的真实模型适配器：经后端网关跑段落标注集，只写预测文件（T-14）。

用法（在仓库根目录；密钥只从环境变量读取，脚本不打印也不写入密钥）：

    $env:DEEPSEEK_API_KEY = "..."; $env:LLM_DEFAULT_MODEL = "deepseek-flash"
    uv run --project backend python scripts/evallib/predict_extract.py \\
        --segments eval/dev/extract-segments.jsonl --prompt-version extract.v1 \\
        --output eval/reports/dev.extract.v1.jsonl
    uv run scripts/run-eval.py --suite extract --model fake \\
        --benchmark eval/dev/extract-segments.jsonl \\
        --predictions eval/reports/dev.extract.v1.jsonl --report eval/reports/dev.extract.md

走线上同一个 `LlmTermExtractor`（同一份词库、提示词、网关），按课程分组、每批最多 40 段。
**金标准 `terms` 不进请求、日志和预测文件**：请求只用 id、text、role、course。
预测文件每行 `{"id", "spans": [{"start", "end", "surface", "lemma", "authority"}],
"model_id", "prompt_version"}`，偏移是码点下标；一批失败时这批每段写
`{"id", "spans": [], "error": <错误码>}`（按全部漏抽计分）。
"""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
from collections.abc import Sequence
from pathlib import Path

_SCRIPTS = Path(__file__).resolve().parents[1]
_BACKEND = _SCRIPTS.parent / "backend"
for _path in (_SCRIPTS, _BACKEND):
    if str(_path) not in sys.path:
        sys.path.insert(0, str(_path))

from app.config import Settings  # noqa: E402
from app.contract.common import CourseContext, SegmentRole, Subject  # noqa: E402
from app.contract.extract import MAX_EXTRACT_SEGMENTS  # noqa: E402
from app.llm.errors import LlmError  # noqa: E402
from app.llm.gateway import create_gateway  # noqa: E402
from app.services.types import Extraction, SourceSegment, TermExtractor  # noqa: E402
from app.terms.extractor import LlmTermExtractor  # noqa: E402
from app.terms.seed import load_default_seed_lexicon  # noqa: E402
from app.translate.prompt import load_template  # noqa: E402
from evallib.extract import SegmentItem, load_segments  # noqa: E402
from evallib.output import atomic_write, check_output_paths, encode  # noqa: E402
from evallib.terms import EvalError  # noqa: E402

DEFAULT_COURSE = "未指定"
Row = dict[str, object]


def source_segment(item: SegmentItem) -> SourceSegment:
    """只读 id、text、role；金标准不进请求。"""
    return SourceSegment(id=item.id, text=item.text, role=SegmentRole(item.role))


def _batches(items: Sequence[SegmentItem]) -> list[tuple[str, list[SegmentItem]]]:
    by_course: dict[str, list[SegmentItem]] = {}
    for item in items:
        by_course.setdefault(item.course or DEFAULT_COURSE, []).append(item)
    return [
        (course, group[i : i + MAX_EXTRACT_SEGMENTS])
        for course, group in by_course.items()
        for i in range(0, len(group), MAX_EXTRACT_SEGMENTS)
    ]


def _rows(batch: list[SegmentItem], extraction: Extraction) -> list[Row]:
    spans: dict[str, list[Row]] = {item.id: [] for item in batch}
    for term in extraction.terms:
        for occ in term.occurrences:
            spans[occ.segment_id].append(
                {
                    "start": occ.start,
                    "end": occ.end,
                    "surface": occ.surface,
                    "lemma": term.lemma,
                    "authority": term.senses[term.chosen_sense_index].authority.value,
                }
            )
    return [
        {
            "id": item.id,
            "spans": sorted(spans[item.id], key=lambda s: s["start"]),  # type: ignore[arg-type,return-value]
            "model_id": extraction.model_id,
            "prompt_version": extraction.prompt_version,
        }
        for item in batch
    ]


async def predict_rows(
    items: Sequence[SegmentItem], extractor: TermExtractor, *, subject: str
) -> list[Row]:
    rows: list[Row] = []
    for course, batch in _batches(items):
        context = CourseContext(
            course_name=course, subject=Subject(subject), textbook=None, syllabus_keywords=[]
        )
        try:
            extraction = await extractor.extract(context, [source_segment(i) for i in batch])
        except LlmError as exc:
            rows += [{"id": item.id, "spans": [], "error": exc.code.value} for item in batch]
            continue
        rows += _rows(batch, extraction)
    return rows


def write_predictions(rows: list[Row], output: Path, *, segments: Path) -> None:
    check_output_paths({"--segments": segments}, {"--output": output})
    text = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows)
    atomic_write(output, encode(text, "预测文件"))


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="经后端网关生成术语抽取的预测文件")
    parser.add_argument("--segments", type=Path, required=True, help="段落标注集 JSONL")
    parser.add_argument("--prompt-version", required=True, help="如 extract.v1")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--subject", default=Subject.CS.value, choices=[s.value for s in Subject])
    return parser.parse_args(argv)


async def _run(args: argparse.Namespace) -> list[Row]:
    settings = Settings()
    if not settings.llm_default_model:
        raise EvalError("需要环境变量 LLM_DEFAULT_MODEL")
    items = load_segments(args.segments)
    try:
        gateway = create_gateway(settings)
    except RuntimeError as exc:
        raise EvalError(str(exc)) from exc
    extractor = LlmTermExtractor(
        gateway,
        lexicon=load_default_seed_lexicon(),
        model_id=settings.llm_default_model,
        template=load_template(args.prompt_version),
    )
    try:
        return await predict_rows(items, extractor, subject=args.subject)
    finally:
        await gateway.aclose()


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        rows = asyncio.run(_run(args))
        write_predictions(rows, args.output, segments=args.segments)
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 2
    failed = sum(1 for row in rows if "error" in row)
    models = sorted({str(row["model_id"]) for row in rows if "model_id" in row})
    print(f"{len(rows)} 段，失败 {failed} 段，模型 {models} → {args.output}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
