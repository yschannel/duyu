"""评测的真实模型适配器：经后端网关逐条翻译基准集里的术语，只写预测文件（T-09）。

用法（在仓库根目录；密钥只从环境变量读取，脚本不打印也不写入密钥）：

    $env:DEEPSEEK_API_KEY = "..."; $env:LLM_DEFAULT_MODEL = "deepseek-flash"
    uv run --project backend python scripts/evallib/predict.py \\
        --benchmark eval/dev/terms.jsonl --prompt-version translate.v1 \\
        --output eval/reports/dev.translate.v1.jsonl
    uv run scripts/run-eval.py --suite terms --model fake \\
        --benchmark eval/dev/terms.jsonl --predictions eval/reports/dev.translate.v1.jsonl \\
        --report eval/reports/dev.md

每条基准把 `context` 当一段原文、`term` 当一个没有指定译法的术语，走线上同一个
`LlmTranslator`（同一份提示词、同一个网关），读回模型在使用声明里给出的译法作为输出。
**`accepted` 不进请求、日志和预测文件**：`term_input` 只读 id、term、context、course。

预测文件每行 `{"id", "output", "model_id", "prompt_version"}`；某条失败时为
`{"id", "output": "", "error": <错误码>}`（按空输出判错）。打分由 `run-eval.py --model fake`
完成，所以同一批预测可以对冻结版和补标后的新版基准各算一次成绩（T-08 转入）。
一条命令只写一个文件；输出路径不能指向基准集（规则同 `output.py`）。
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
from app.contract.common import Authority, CourseContext, SegmentRole, Subject  # noqa: E402
from app.llm.errors import LlmError  # noqa: E402
from app.llm.gateway import create_gateway  # noqa: E402
from app.services.types import SegmentBinding, TranslateInput, Translator  # noqa: E402
from app.translate.llm_translator import LlmTranslator  # noqa: E402
from app.translate.prompt import load_template  # noqa: E402
from evallib.output import atomic_write, check_output_paths, encode  # noqa: E402
from evallib.terms import EvalError, TermItem, load_terms  # noqa: E402

TERM_ID = "t1"
DEFAULT_COURSE = "未指定"


def term_input(item: TermItem) -> TranslateInput:
    """基准条目 → 一段原文 + 一个没有指定译法的术语。只读 id、term、context，不读 accepted。"""
    start = item.context.lower().find(item.term.lower())
    end = start + len(item.term) if start >= 0 else 0
    binding = SegmentBinding(
        term_id=TERM_ID,
        source=item.term,
        start=max(start, 0),
        end=end,
        translation=None,
        authority=Authority.MODEL,
        confidence=0.0,
    )
    return TranslateInput(
        id=item.id, text=item.context, role=SegmentRole.BODY, bindings=(binding,)
    )


def _course(item: TermItem, subject: str) -> CourseContext:
    return CourseContext(
        course_name=item.course or DEFAULT_COURSE,
        subject=Subject(subject),
        textbook=None,
        syllabus_keywords=[],
    )


async def predict_rows(
    items: Sequence[TermItem], translator: Translator, *, subject: str
) -> list[dict[str, str]]:
    rows: list[dict[str, str]] = []
    for item in items:
        try:
            result = await translator.translate(_course(item, subject), "zh-CN", term_input(item))
        except LlmError as exc:
            rows.append({"id": item.id, "output": "", "error": exc.code.value})
            continue
        rows.append(
            {
                "id": item.id,
                "output": result.term_usage[0].used_translation,
                "model_id": result.model_id,
                "prompt_version": result.prompt_version,
            }
        )
    return rows


def write_predictions(rows: list[dict[str, str]], output: Path, *, benchmark: Path) -> None:
    check_output_paths({"--benchmark": benchmark}, {"--output": output})
    text = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows)
    atomic_write(output, encode(text, "预测文件"))


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="经后端网关生成术语基准的预测文件")
    parser.add_argument("--benchmark", type=Path, required=True)
    parser.add_argument("--prompt-version", required=True, help="如 translate.v1")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--subject", default=Subject.CS.value, choices=[s.value for s in Subject])
    return parser.parse_args(argv)


async def _run(args: argparse.Namespace) -> list[dict[str, str]]:
    settings = Settings()
    if not settings.llm_default_model:
        raise EvalError("需要环境变量 LLM_DEFAULT_MODEL（用上游实际返回的具体模型名）")
    items = load_terms(args.benchmark)
    try:
        gateway = create_gateway(settings)
    except RuntimeError as exc:
        raise EvalError(str(exc)) from exc
    translator = LlmTranslator(
        gateway,
        model_id=settings.llm_default_model,
        template=load_template(args.prompt_version),
    )
    try:
        return await predict_rows(items, translator, subject=args.subject)
    finally:
        await gateway.aclose()


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        rows = asyncio.run(_run(args))
        write_predictions(rows, args.output, benchmark=args.benchmark)
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 2
    failed = sum(1 for row in rows if "error" in row)
    models = sorted({row["model_id"] for row in rows if "model_id" in row})
    print(f"{len(rows)} 条，失败 {failed} 条，模型 {models} → {args.output}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
