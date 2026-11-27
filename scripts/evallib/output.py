"""输出文件的安全写入。

规则（Codex 第一、二轮审查后确定）：
1. 一条命令只写一个文件（--report 与 --write-baseline 在 argparse 里互斥）：
   两个文件无法一起原子替换，第二个失败时第一个已经换掉了。
2. 输出路径不能指向输入文件；唯一例外是 --write-baseline 与 --baseline 相同
   （旧基线先读进内存再比较，然后才替换）。Windows 会去掉路径末尾的点和空格，
   所以比较时同时用 abspath（与 Windows 打开文件时的规则一致）。
3. 先编码成字节，编码失败时不动任何文件。
4. 先写同目录的临时文件再 os.replace，失败时旧文件保持原样。
   已知限制：覆盖后的新文件使用所在目录的继承权限，不保留旧文件单独设置的权限
   （标准库无法复制 Windows ACL）。输出只是报告和基线，不含用户原文。
"""

from __future__ import annotations

import contextlib
import os
import tempfile
from pathlib import Path

from evallib.terms import EvalError

ALLOWED_SAME = {("--write-baseline", "--baseline")}


def _key(p: Path) -> str:
    return os.path.normcase(os.path.abspath(p))


def _same(a: Path, b: Path) -> bool:
    if a.exists() and b.exists() and os.path.samefile(a, b):
        return True
    if _key(a) == _key(b):
        return True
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
