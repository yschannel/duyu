"""术语抽取段落标注集的准备脚本（T-14 方案 A 的 [人] 前置步骤）：抽段 + DeepSeek 预标。

用法（在仓库根目录；密钥只从环境变量读取）：

    $env:DEEPSEEK_API_KEY = "..."; $env:LLM_DEFAULT_MODEL = "deepseek-flash"
    uv run --project backend python scripts/evallib/annotate_extract.py \\
        --pdf <教材 PDF> --course 数据结构 \\
        --dev eval/dev/extract-segments.jsonl \\
        --benchmark eval/benchmark/extract-segments.jsonl

1. 用 `pdftotext`（poppler 命令行工具，不是 Python 依赖；PATH 里没有时找 Git for Windows 自带的
   那一份，或用 `--pdftotext` 指定）转成文本，排版连字（ﬁ、ﬀ 等）展开成普通字母，
   按空行切段，把段内换行
   并成空格；跳过行尾有断词连字符、像代码、太短太长、非英文为主的段；
2. 用固定种子抽 `FORMULA_QUOTA` 段含公式或变量的段落和其余普通段落，共 `TOTAL` 段，
   打乱后编号 `ext-0001`…，前 `DEV_COUNT` 段写开发集，其余写测试集（编号看不出所属集合）；
3. 每段经后端网关请 DeepSeek 预标术语写法（只要写法，不要偏移、译法），
   在原文里找不到的写法丢掉；本人核对、修改 `terms` 后才算金标准。
脚本只打印计数，不打印段落和术语内容（测试集由人核对，agent 不读）。
"""

from __future__ import annotations

import argparse
import asyncio
import json
import random
import re
import shutil
import subprocess
import sys
from collections.abc import Sequence
from pathlib import Path

_SCRIPTS = Path(__file__).resolve().parents[1]
_BACKEND = _SCRIPTS.parent / "backend"
for _path in (_SCRIPTS, _BACKEND):
    if str(_path) not in sys.path:
        sys.path.insert(0, str(_path))

from app.config import Settings  # noqa: E402
from app.llm.gateway import LlmGateway, create_gateway  # noqa: E402
from app.llm.types import LlmRequest, Message, SamplingParams  # noqa: E402
from evallib.extract import gold_spans  # noqa: E402
from evallib.output import atomic_write, check_output_paths, encode  # noqa: E402
from evallib.terms import EvalError  # noqa: E402

SEED = 20261208
TOTAL = 30
DEV_COUNT = 10
FORMULA_QUOTA = 5
BATCH = 3  # 一次请求的段落数：太多时回答容易超长被截断
MAX_TOKENS = 16384  # deepseek-flash 会先在推理上花掉输出额度
MIN_CHARS, MAX_CHARS = 250, 1200
_CODE = re.compile(r"[{};]\s*$|^\s*(public|private|int|void|return|for|while|if)\b", re.M)
_FORMULA = re.compile(r"O\(|=|\^|(?<![A-Za-z'])(?![aAI](?![A-Za-z]))[A-Za-z](?![A-Za-z'])")
_SKIP_START = re.compile(r"^(Exercise|Figure|Table|Algorithm|Listing)\b")

ANNOTATOR_PROMPT = """You annotate technical terms in English textbook paragraphs for a term \
extraction benchmark. The course is given in "course".
For each paragraph list every technical term of the subject as it is written in the text: \
noun phrases naming concepts, data structures, algorithms, operations, properties or measures, \
including basic words such as "node" or "array" when used technically. Take the longest complete \
term ("complete binary tree", not "binary tree" inside it).
Do not list formulas, variables, single letters, numbers, complexity bounds, code identifiers, \
people's names alone, or general English words.
Copy each term exactly as written in the paragraph; list each distinct written form once.
Reply with one JSON object only: {"terms": [{"id": "<paragraph id>", "surface": "<exact text>"}]}"""
REPAIR_PROMPT = (
    "Your previous reply was not the required JSON object. Reply again with the complete "
    'JSON object only: {"terms": [{"id": "<paragraph id>", "surface": "<exact text>"}]}'
)


# pdftotext 原样输出排版连字（ﬁ 是 U+FB01 一个字符），后端的术语规则只认 ASCII 字母，
# 词库也按普通拼写查；2026-12-08 本人决定：标注集里一律展开成普通字母
LIGATURES = {"\ufb00": "ff", "\ufb01": "fi", "\ufb02": "fl", "\ufb03": "ffi", "\ufb04": "ffl",
             "\ufb05": "st", "\ufb06": "st"}  # fmt: skip
_LIGATURE = re.compile("[" + "".join(LIGATURES) + "]")


def expand_ligatures(text: str) -> tuple[str, int]:
    """把连字展开成普通字母，返回展开后的文本和替换次数。"""
    return _LIGATURE.subn(lambda m: LIGATURES[m.group()], text)


def paragraphs(raw: str) -> list[str]:
    """pdftotext 的输出按空行（或换页）切段，段内换行并成一个空格；有断词连字符的段整段丢掉。"""
    result = []
    for block in re.split(r"\n\s*\n|\f", raw):
        lines = [line.strip() for line in block.splitlines() if line.strip()]
        if not lines or any(re.search(r"[A-Za-z]-$", line) for line in lines[:-1]):
            continue
        result.append(expand_ligatures(" ".join(lines))[0])
    return result


def usable(text: str) -> bool:
    if not MIN_CHARS <= len(text) <= MAX_CHARS or _SKIP_START.match(text) or _CODE.search(text):
        return False
    ascii_letters = sum(ch.isascii() and (ch.isalpha() or ch.isspace()) for ch in text)
    return ascii_letters / len(text) >= 0.85


def pick(candidates: Sequence[str], *, seed: int = SEED) -> list[str]:
    """固定种子抽 TOTAL 段，其中含公式或变量的至少 FORMULA_QUOTA 段；结果打乱。"""
    rng = random.Random(seed)
    unique = list(dict.fromkeys(candidates))
    formula = [t for t in unique if _FORMULA.search(t)]
    plain = [t for t in unique if not _FORMULA.search(t)]
    if len(formula) < FORMULA_QUOTA or len(unique) < TOTAL:
        raise EvalError(f"可用段落不够：共 {len(unique)} 段，含公式 {len(formula)} 段")
    chosen = rng.sample(formula, FORMULA_QUOTA)
    rest = [t for t in plain + formula if t not in chosen]
    chosen += rng.sample(rest, TOTAL - FORMULA_QUOTA)
    rng.shuffle(chosen)
    return chosen


def parse_annotation(raw: str, texts: dict[str, str]) -> dict[str, list[str]]:
    """模型回答 → 每段的术语写法；在原文里找不到（整词）的写法丢掉。格式错时抛 EvalError。"""
    # 只取第一个 { 到最后一个 } 之间：容忍代码块围栏和前后的说明文字
    start, end = raw.find("{"), raw.rfind("}")
    try:
        obj = json.loads(raw[start : end + 1]) if 0 <= start < end else None
    except ValueError:
        obj = None
    if obj is None:
        raise EvalError("预标回答不是 JSON")
    items = obj.get("terms") if isinstance(obj, dict) else None
    if not isinstance(items, list):
        raise EvalError("预标回答缺少 terms 列表")
    found: dict[str, list[str]] = {pid: [] for pid in texts}
    for item in items:
        if not isinstance(item, dict):
            continue
        pid, surface = item.get("id"), item.get("surface")
        if pid not in texts or not isinstance(surface, str) or not surface.strip():
            continue
        try:
            gold_spans(texts[pid], [surface])
        except EvalError:
            continue
        if surface not in found[pid]:
            found[pid].append(surface)
    return found


async def annotate(
    gateway: LlmGateway, model_id: str, course: str, texts: dict[str, str]
) -> dict[str, list[str]]:
    """一批段落请模型预标；回答不合格式时重试一次（temperature 0 下靠修复提示换出不同回答）。

    失败时的错误只带 finish_reason 和回答长度，不带回答内容（可能回显原文）。
    """
    payload = {"course": course, "paragraphs": [{"id": k, "text": v} for k, v in texts.items()]}
    messages: tuple[Message, ...] = (
        Message(role="system", content=ANNOTATOR_PROMPT),
        Message(role="user", content=json.dumps(payload, ensure_ascii=False)),
    )
    params = SamplingParams(temperature=0.0, max_tokens=MAX_TOKENS, json_output=True)
    problem = ""
    for _ in range(2):
        result = await gateway.complete(
            LlmRequest(model_id=model_id, messages=messages, params=params)
        )
        try:
            return parse_annotation(result.text, texts)
        except EvalError as exc:
            problem = f"{exc}（finish_reason={result.finish_reason}，回答 {len(result.text)} 字符）"
            messages = (
                *messages,
                Message(role="assistant", content=result.text),
                Message(role="user", content=REPAIR_PROMPT),
            )
    raise EvalError(f"段落 {list(texts)} 两次预标都失败：{problem}")


async def annotate_all(
    gateway: LlmGateway, model_id: str, course: str, texts: dict[str, str]
) -> tuple[dict[str, list[str]], list[str]]:
    """按 BATCH 段一批预标；一批失败就拆成单段重试，单段仍失败的留空并返回其 id。"""
    terms: dict[str, list[str]] = {}
    failed: list[str] = []
    keys = list(texts)
    for i in range(0, len(keys), BATCH):
        batch = {k: texts[k] for k in keys[i : i + BATCH]}
        try:
            terms |= await annotate(gateway, model_id, course, batch)
            continue
        except EvalError as exc:
            print(f"{exc}；改为逐段重试", file=sys.stderr)
        for key, text in batch.items():
            try:
                terms |= await annotate(gateway, model_id, course, {key: text})
            except EvalError as exc:
                print(str(exc), file=sys.stderr)
                terms[key] = []
                failed.append(key)
    return terms, failed


GIT_PDFTOTEXT = Path("C:/Program Files/Git/mingw64/bin/pdftotext.exe")


def find_pdftotext(explicit: Path | None) -> str:
    """显式给的路径优先；否则先找 PATH，再找 Git for Windows 自带的。

    PowerShell 的 PATH 里没有 Git 的 mingw64/bin，只有 Git Bash 里有。
    """
    if explicit is not None:
        if not explicit.is_file():
            raise EvalError(f"--pdftotext 指定的 {explicit} 不存在")
        return str(explicit)
    found = shutil.which("pdftotext") or (str(GIT_PDFTOTEXT) if GIT_PDFTOTEXT.is_file() else None)
    if found is None:
        raise EvalError(
            "找不到 pdftotext：请安装 poppler，或用 --pdftotext 指定 pdftotext.exe 的路径"
        )
    return found


def pdf_text(pdf: Path, pdftotext: str = "pdftotext") -> str:
    try:
        done = subprocess.run(
            [pdftotext, "-enc", "UTF-8", str(pdf), "-"],
            capture_output=True,
            check=True,
        )
    except (OSError, subprocess.CalledProcessError) as exc:
        raise EvalError(f"pdftotext 转换失败：{exc}") from exc
    return done.stdout.decode("utf-8", errors="replace")


def rows_for(
    chosen: list[str], course: str, terms: dict[str, list[str]]
) -> list[dict[str, object]]:
    return [
        {"id": f"ext-{i:04d}", "course": course, "role": "BODY", "text": text,
         "terms": terms.get(f"ext-{i:04d}", [])}
        for i, text in enumerate(chosen, 1)
    ]  # fmt: skip


async def _run(args: argparse.Namespace) -> list[dict[str, object]]:
    settings = Settings()
    if not settings.llm_default_model:
        raise EvalError("需要环境变量 LLM_DEFAULT_MODEL")
    raw = pdf_text(args.pdf, find_pdftotext(args.pdftotext))
    chosen = pick([t for t in paragraphs(raw) if usable(t)])
    texts = {f"ext-{i:04d}": text for i, text in enumerate(chosen, 1)}
    try:
        gateway = create_gateway(settings)
    except RuntimeError as exc:
        raise EvalError(str(exc)) from exc
    try:
        terms, failed = await annotate_all(gateway, settings.llm_default_model, args.course, texts)
    finally:
        await gateway.aclose()
    if failed:
        print(f"这些段落预标失败，terms 留空，请手工标注：{failed}", file=sys.stderr)
    return rows_for(chosen, args.course, terms)


def _dump(rows: list[dict[str, object]]) -> bytes:
    return encode("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows), "标注集")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="抽段并用 DeepSeek 预标术语，供本人核对")
    parser.add_argument("--pdf", type=Path, required=True)
    parser.add_argument("--course", required=True)
    parser.add_argument(
        "--pdftotext", type=Path, help="pdftotext.exe 的路径；默认先找 PATH 再找 Git 自带的"
    )
    parser.add_argument("--dev", type=Path, required=True)
    parser.add_argument("--benchmark", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        check_output_paths({"--pdf": args.pdf}, {"--dev": args.dev, "--benchmark": args.benchmark})
        rows = asyncio.run(_run(args))
        atomic_write(args.dev, _dump(rows[:DEV_COUNT]))
        atomic_write(args.benchmark, _dump(rows[DEV_COUNT:]))
    except EvalError as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 2
    total = sum(len(r["terms"]) for r in rows)  # type: ignore[arg-type]
    counts = f"开发集 {DEV_COUNT} 段、测试集 {TOTAL - DEV_COUNT} 段"
    print(f"{counts}，预标写法共 {total} 个", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
