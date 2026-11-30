"""输出文件的安全写入。

规则（Codex 第一、二轮审查后确定）：
1. 一条命令只写一个文件（--report 与 --write-baseline 在 argparse 里互斥）：
   两个文件无法一起原子替换，第二个失败时第一个已经换掉了。
2. 输出路径不能指向输入文件；唯一例外是 --write-baseline 与 --baseline 相同
   （旧基线先读进内存再比较，然后才替换）。两个路径都存在时按文件身份比较
   （samefile，覆盖符号链接和硬链接）；否则按各平台打开文件时的规则比较：
   Windows 按字面消去 `..`、去掉末尾的点和空格（abspath），POSIX 逐级解析符号链接
   （realpath；abspath 会先消去 `..`，把 link/../x 误当成 ./x）。
3. 先编码成字节，编码失败时不动任何文件。
4. 先写同目录的临时文件再 os.replace，失败时旧文件保持原样；临时文件删不掉时
   仍报原来的错误，并在报错里给出残留的临时文件路径；临时文件建在解析后的父目录。
   已知限制：覆盖后的新文件使用所在目录的继承权限，不保留旧文件单独设置的权限
   （标准库无法复制 Windows ACL）。输出只是报告和基线，不含用户原文。
"""

from __future__ import annotations

import os
import tempfile
from pathlib import Path

from evallib.terms import EvalError

ALLOWED_SAME = {("--write-baseline", "--baseline")}


def _resolve(p: Path | str) -> str:
    """按各平台打开文件时的规则得到绝对路径（见模块说明第 2 条）。"""
    return os.path.abspath(p) if os.name == "nt" else os.path.realpath(p)


def _key(p: Path) -> str:
    return os.path.normcase(_resolve(p))


def _same(a: Path, b: Path) -> bool:
    if a.exists() and b.exists():
        return os.path.samefile(a, b)
    return _key(a) == _key(b)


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


def _reason(exc: OSError) -> str:
    return exc.strerror or str(exc)


def _remove(tmp: str) -> str | None:
    """删除临时文件；删不掉时返回原因，不抛出，免得盖住原来的错误。"""
    try:
        os.unlink(tmp)
    except FileNotFoundError:
        return None
    except OSError as exc:
        return _reason(exc)
    return None


def atomic_write(path: Path, data: bytes) -> None:
    if path.is_dir():
        raise EvalError(f"输出路径是一个目录：{path}")
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        # 临时文件建在解析后的实际目录：不依赖 mkstemp 自己是否做 abspath（做了的话
        # POSIX 上 link/../x 会落到别的目录，os.replace 可能跨文件系统）。只解析父目录，
        # 输出路径本身是符号链接时照旧替换链接，不改对外行为。
        fd, tmp = tempfile.mkstemp(
            dir=_resolve(path.parent), prefix=f".{path.name}.", suffix=".tmp"
        )
    except OSError as exc:
        raise EvalError(f"写入 {path} 失败：{_reason(exc)}") from exc
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
        os.replace(tmp, path)
    except BaseException as exc:
        leftover = _remove(tmp)
        note = "" if leftover is None else f"；临时文件 {tmp} 删除失败（{leftover}），请手动删除"
        if not isinstance(exc, OSError):
            if note:
                exc.add_note(note.lstrip("；"))
            raise
        raise EvalError(f"写入 {path} 失败：{_reason(exc)}{note}") from exc
