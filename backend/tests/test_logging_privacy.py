"""日志不记录用户原文（根 AGENTS.md 第 5 节），用实际的 Uvicorn 启动方式和日志配置验证。

T-03 转入的两条用例：
1. 用 Dockerfile 里同样的 uvicorn 命令和 `app/log_config.json` 起服务，覆盖成功、失败段落、
   400、401 的入站请求，断言进程全部输出里没有原文标记；
2. 导入网关会把 httpx / httpcore 压到 WARNING（`app/llm/deepseek.py`），日志配置里也显式写了
   WARNING；在最终配置生效之后检查这两个 logger 的级别，无论网关先导入还是后导入。
"""

import json
import os
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

import pytest

BACKEND_DIR = Path(__file__).resolve().parent.parent
LOG_CONFIG = "app/log_config.json"
MARKER = "SOURCE_MARKER_4e7a"
TOKEN = "privacy-token"
COURSE = {"course_name": "c", "subject": "CS", "textbook": None, "syllabus_keywords": []}


def _free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def _post(port: int, path: str, body: dict[str, Any] | bytes, token: str | None = TOKEN) -> int:
    data = body if isinstance(body, bytes) else json.dumps(body).encode()
    headers = {"content-type": "application/json"}
    if token is not None:
        headers["X-Duyu-Token"] = token
    request = urllib.request.Request(
        f"http://127.0.0.1:{port}/v1{path}", data=data, headers=headers, method="POST"
    )
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            response.read()
            return response.status
    except urllib.error.HTTPError as exc:
        return exc.code


def _wait_until_healthy(port: int, proc: subprocess.Popen[bytes]) -> None:
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        if proc.poll() is not None:
            raise AssertionError("uvicorn 提前退出")
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/v1/health", timeout=1):
                return
        except OSError:
            time.sleep(0.2)
    raise AssertionError("uvicorn 没有在 30 秒内就绪")


def _exercise(port: int) -> list[int]:
    text = f"A binary heap {MARKER}."
    extract = {"course": COURSE, "segments": [{"id": "s1", "text": text, "role": "BODY"}]}
    blocked = {"id": "s2", "text": f"MOCK_CONTENT_BLOCKED {MARKER}", "role": "BODY", "bindings": []}
    translate = {
        "course": COURSE,
        "target_lang": "zh-CN",
        "segments": [{"id": "s1", "text": text, "role": "BODY", "bindings": []}, blocked],
    }
    return [
        _post(port, "/terms/extract", extract),
        _post(port, "/translate", translate),
        _post(port, "/terms/extract", {**extract, "segments": [{"id": MARKER}]}),
        _post(port, "/terms/extract", f'{{"x": "{MARKER}'.encode()),
        _post(port, "/translate", translate, token=None),
    ]


@pytest.mark.parametrize("log_level", ["info", "trace"])
def test_uvicorn_output_never_contains_source_text(log_level: str, tmp_path: Path) -> None:
    port = _free_port()
    env = {**os.environ, "DUYU_BETA_TOKENS": TOKEN, "PYTHONUNBUFFERED": "1"}
    command = [
        sys.executable, "-m", "uvicorn", "--factory", "app.main:create_app",
        "--host", "127.0.0.1", "--port", str(port),
        "--log-config", LOG_CONFIG, "--log-level", log_level,
    ]  # fmt: skip
    # 输出写进文件而不是管道：trace 级日志很多，管道写满后 uvicorn 会卡在写日志上
    log_path = tmp_path / "uvicorn.log"
    with log_path.open("wb") as log_file:
        proc = subprocess.Popen(
            command, cwd=BACKEND_DIR, env=env, stdout=log_file, stderr=subprocess.STDOUT
        )
        try:
            _wait_until_healthy(port, proc)
            statuses = _exercise(port)
        finally:
            proc.terminate()
            proc.wait(timeout=30)
    output = log_path.read_text(encoding="utf-8", errors="replace")

    assert statuses == [200, 200, 400, 400, 401]
    assert "POST /v1/terms/extract" in output  # 访问日志确实被捕获到了
    assert "POST /v1/translate" in output
    assert MARKER not in output


LEVEL_SCRIPT = """
import json, logging, sys
import uvicorn.config
if sys.argv[1] == "gateway-first":
    import app.llm.gateway
uvicorn.config.Config(
    "app.main:create_app", factory=True, log_config=sys.argv[2], log_level="trace"
)
if sys.argv[1] == "gateway-last":
    import app.llm.gateway
names = ["httpx", "httpcore", "httpcore.http11", "httpx._client"]
print(json.dumps({n: logging.getLogger(n).getEffectiveLevel() for n in names}))
"""


@pytest.mark.parametrize("order", ["gateway-first", "gateway-last", "no-gateway"])
def test_http_client_loggers_stay_at_warning_after_final_config(order: str) -> None:
    result = subprocess.run(
        [sys.executable, "-c", LEVEL_SCRIPT, order, LOG_CONFIG],
        cwd=BACKEND_DIR,
        capture_output=True,
        text=True,
        check=True,
    )

    levels = json.loads(result.stdout.strip().splitlines()[-1])
    assert all(level >= 30 for level in levels.values()), levels
