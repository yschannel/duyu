"""输出文件的安全写入。

三条规则（Codex 第一轮审查后加入）：
1. 输出路径不能指向输入文件，两个输出也不能是同一个文件；
   唯一的例外是 --write-baseline 与 --baseline 相同（先读进内存，再原地更新）。
2. 先把所有输出编码成字节，编码失败时一个文件都不写。
3. 每个文件先写到同目录的临时文件再 os.replace，写失败时旧文件保持原样；
   先写报告、后写基线，报告写不出时旧基线不会被替换。
"""

from __future__ import annotations

import contextlib
import os
import tempfile
from pathlib import Path

from evallib.terms import EvalError

ALLOWED_SAME = {("--write-baseline", "--baseline")}


def _same(a: Path, b: Path) -> bool:
    if a.exists() and b.exists():
        return os.path.samefile(a, b)
    return os.path.normcase(a.resolve()) == os.path.normcase(b.resolve())


def check_output_paths(inputs: dict[str, Path | None], outputs: dict[str, Path | None]) -> None:
    outs = [(name, p) for name, p in outputs.items() if p is not None]
    ins = [(name, p) for name, p in inputs.items() if p is not None]
    for i, (out_name, out) in enumerate(outs):
        for other_name, other in outs[i + 1 :]:
            if _same(out, other):
                raise EvalError(f"{out_name} 和 {other_name} 不能是同一个文件：{out}")
        for in_name, inp in ins:
            if (out_name, in_name) not in ALLOWED_SAME and _same(out, inp):
                raise EvalError(f"{out_name} 不能覆盖 {in_name} 的输入文件：{out}")


def encode(text: str, what: str) -> bytes:
    try:
        return text.encode("utf-8")
    except UnicodeEncodeError as exc:
        raise EvalError(
            f"{what}含有无法编码为 UTF-8 的字符（位置 {exc.start}，常见原因是 JSON 里的"
            "孤立代理项如 \\ud800）；请检查基准集和预测文件"
        ) from exc


def atomic_write(path: Path, data: bytes) -> None:
    if path.is_dir():
        raise EvalError(f"输出路径是一个目录：{path}")
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}.", suffix=".tmp")
        try:
            with os.fdopen(fd, "wb") as f:
                f.write(data)
            os.replace(tmp, path)
        except BaseException:
            with contextlib.suppress(FileNotFoundError):
                os.unlink(tmp)
            raise
    except OSError as exc:
        raise EvalError(f"写入 {path} 失败：{exc.strerror or exc}") from exc
