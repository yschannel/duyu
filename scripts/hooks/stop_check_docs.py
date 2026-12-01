#!/usr/bin/env python3
"""Claude Code 的 Stop hook：会话每次准备结束时跑一遍 scripts/check-docs.py。

- 通过：什么都不输出。
- 不通过：再把 origin/main 的快照跑一遍那边自己的 check-docs，比较两边的 ERROR 行。
  - 有 main 上没有的错误（本分支引入的）：在 stdout 输出 {"decision": "block", "reason": …}，
    Claude Code 会把理由交给 Claude，让它先修好再结束。
  - 全是 main 上已有的：只输出 {"systemMessage": …} 提醒，不拦截，免得每轮都被别人的问题拦一次。
  - main 那边跑不出来（没有 origin/main、超时、有子模块、文件名写不出来等）、输出里认不出 ERROR 行、
    或检查器往 stderr 写了东西（崩溃，已有的 ERROR 不能掩盖它）：照旧拦截，宁可多拦。
- main 的快照：对源仓库只做只读的 rev-parse、ls-tree、cat-file（禁止部分克隆按需下载对象），
  按 blob 原样写进本次新建的系统临时目录，逐段校验 cat-file 输出的长度
  （没有 export-ignore / export-subst / 换行转换）；快照里 git init 后用 update-index --index-info 直接
  登记 main 的文件清单（不写对象文件，已跟踪但被 .gitignore 匹配的文件也能被 ls-files 列出）。
  快照里的 git 和检查器都去掉继承的 GIT_* 环境变量、不读全局和系统 git 配置，碰不到源仓库，也不执行钩子。
  所有步骤共用 60 秒预算；finally 只删本次新建的那个目录，不扫描、不清理别的目录。
  被强制终止时可能在系统临时目录留下一个约 1 MB 的快照，不含 .anon-words，由系统临时目录的清理负责。
- stdin 里 stop_hook_active 为 true（这一轮已经被拦过一次）：直接放行，避免反复拦截。
脚本自己的退出码永远是 0：拦截只靠 JSON 表达。.claude/settings.json 里的命令再把启动器（uv）的
任何失败统一改成退出码 1，于是"退出码 2 = 拦截"这条路完全不用，启动失败只会作为非阻塞错误报告出来。
只用标准库。
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Callable, TextIO

ROOT = Path(__file__).resolve().parents[2]
SNAPSHOT_PREFIX = "check-docs-main-"
MAIN_TIMEOUT = 60  # 秒；跑 main 的所有步骤共用；必须明显短于 .claude/settings.json 的 120 秒，保证 finally 来得及清理
# 本机的匿名检查词表 .anon-words 不复制到快照：词表不能离开仓库目录。代价是匿名错误一律算新错误、照拦。


def run_check_docs(
    root: Path = ROOT, timeout: float | None = None, env: dict[str, str] | None = None,
) -> subprocess.CompletedProcess:
    # Windows 上子进程默认按 GBK 输出，这里统一成 UTF-8，和下面的解码一致
    env = {**(os.environ if env is None else env), "PYTHONIOENCODING": "utf-8"}
    return subprocess.run(
        [sys.executable, str(root / "scripts" / "check-docs.py")],
        cwd=root, capture_output=True, text=True, encoding="utf-8", errors="replace", env=env, timeout=timeout,
    )


def error_lines(output: str) -> set[str]:
    return {line.strip() for line in output.splitlines() if line.startswith("ERROR")}


def inherited_env() -> dict[str, str]:
    return dict(os.environ)


def source_env() -> dict[str, str]:
    """读源仓库用的环境：保留继承的设置（和本次 check-docs 读的是同一个仓库），但禁止部分克隆按需下载对象。

    否则缺 blob 时 cat-file 会去远端抓取、往源仓库写 pack；禁止后缺对象就报错，走"基线未知、照旧拦截"。
    两道开关：GIT_NO_LAZY_FETCH 只有 Git 2.44 起才认，旧版会悄悄忽略；GIT_ALLOW_PROTOCOL 设成空
    禁止所有传输协议，旧版也认。这三条命令只读本地对象库，本来就不需要联网。
    """
    return {**inherited_env(), "GIT_NO_LAZY_FETCH": "1", "GIT_ALLOW_PROTOCOL": ""}


def isolated_env() -> dict[str, str]:
    """快照里用的环境：去掉 GIT_DIR、GIT_INDEX_FILE 等继承变量，不读全局和系统配置（钩子、fsmonitor、autocrlf）。"""
    env = {k: v for k, v in inherited_env().items() if not k.upper().startswith("GIT_")}
    env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, GIT_TERMINAL_PROMPT="0")
    return env


def _git(cwd: Path, *args: str, timeout: float, env: dict[str, str] | None = None, input: bytes | None = None) -> bytes:
    return subprocess.run(
        ["git", *args], cwd=cwd, input=input, capture_output=True, check=True, timeout=timeout, env=env,
    ).stdout


def _safe_parts(name: str) -> list[str]:
    parts = name.split("/")
    if any(p in ("", ".", "..") or ":" in p or "\\" in p for p in parts):
        raise ValueError(f"快照里写不出这个文件名：{name!r}")
    return parts


def write_snapshot(root: Path, commit: str, tree: Path, left: Callable[[], float]) -> bytes:
    """把 commit 的每个 blob 原样写进 tree，返回 ls-tree -z 的原始清单（之后直接交给 update-index）。"""
    listing = _git(root, "ls-tree", "-r", "-z", "--full-tree", commit, timeout=left(), env=source_env())
    entries: list[tuple[list[str], str]] = []
    for record in filter(None, listing.split(b"\0")):
        meta, name = record.split(b"\t", 1)
        _mode, kind, sha = meta.decode("ascii").split()
        if kind != "blob":
            raise ValueError(f"不是普通文件（如子模块）：{name!r}")
        entries.append((_safe_parts(name.decode("utf-8")), sha))
    request = "".join(f"{s}\n" for _, s in entries).encode()
    blobs = _git(root, "cat-file", "--batch", timeout=left(), env=source_env(), input=request)
    pos = 0
    for parts, sha in entries:
        newline = blobs.index(b"\n", pos)
        got_sha, kind, size = blobs[pos:newline].decode("ascii").split()
        if got_sha != sha or kind != "blob":
            raise ValueError(f"cat-file 返回的不是预期的 blob：{sha}")
        start, end = newline + 1, newline + 1 + int(size)
        if blobs[end:end + 1] != b"\n":  # 每段内容后面必须正好跟一个换行，否则输出被截断或错位
            raise ValueError(f"cat-file 输出长度不对：{sha}")
        target = tree.joinpath(*parts)
        target.parent.mkdir(parents=True, exist_ok=True)
        with open(target, "xb") as handle:  # x：只新建，不覆盖、不跟随已有的任何东西
            handle.write(blobs[start:end])
        pos = end + 1
    if pos != len(blobs):
        raise ValueError("cat-file 输出里有多余内容")
    return listing


def main_errors(root: Path = ROOT, timeout: float = MAIN_TIMEOUT) -> set[str] | None:
    """在 origin/main 的快照里跑那边自己的 check-docs，返回 ERROR 行；跑不出来或超时返回 None。"""
    deadline = time.monotonic() + timeout

    def left() -> float:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise subprocess.TimeoutExpired("check-docs@origin/main", timeout)
        return remaining

    tree: Path | None = None
    try:
        commit = _git(root, "rev-parse", "--verify", "-q", "origin/main^{commit}", timeout=left(), env=source_env())
        commit = commit.decode("ascii").strip()
        tree = Path(tempfile.mkdtemp(prefix=SNAPSHOT_PREFIX))
        listing = write_snapshot(root, commit, tree, left)
        env = isolated_env()
        _git(tree, "init", "-q", timeout=left(), env=env)
        _git(tree, "update-index", "-z", "--index-info", timeout=left(), env=env, input=listing)
        return error_lines(run_check_docs(tree, timeout=left(), env=env).stdout)
    except (OSError, ValueError, subprocess.SubprocessError):
        return None
    finally:
        if tree is not None:
            shutil.rmtree(tree, ignore_errors=True)


def already_blocked(raw: str) -> bool:
    try:
        payload = json.loads(raw) if raw.strip() else {}
    except json.JSONDecodeError:
        return False
    return isinstance(payload, dict) and payload.get("stop_hook_active") is True


def decide(output: str, crashed: bool, baseline: Callable[[], set[str] | None]) -> dict[str, str]:
    errors = error_lines(output)
    known = baseline() if errors and not crashed else None
    new = errors - known if known is not None else errors
    if crashed or not errors or new:
        listed = "".join(f"{line}\n" for line in sorted(new)) if known is not None else ""
        head = f"其中 main 上没有、由本分支引入的：\n{listed}\n完整输出：\n" if listed else ""
        return {"decision": "block", "reason": "scripts/check-docs.py 没有通过，请先修好再结束。" + head + output}
    return {"systemMessage": "check-docs 没有通过，但错误都是 origin/main 上已有的，没有拦截：\n" + output}


def run(
    stdin: TextIO,
    stdout: TextIO,
    check: Callable[[], subprocess.CompletedProcess],
    baseline: Callable[[], set[str] | None] = main_errors,
) -> int:
    if already_blocked(stdin.read()):
        return 0
    result = check()
    if result.returncode == 0:
        return 0
    crashed = bool(result.stderr.strip())  # check-docs 只往 stdout 写 ERROR；stderr 有内容说明检查器本身出错了
    stdout.write(json.dumps(decide(result.stdout + result.stderr, crashed, baseline), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(run(sys.stdin, sys.stdout, run_check_docs))
