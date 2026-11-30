"""真实翻译实现在最终的 Uvicorn 日志配置下接本机假上游（T-06 Codex 转入 T-09 的用例）。

覆盖：出站失败（上游 500，且错误体回显原文）、流中意外异常，两者都只影响该段，其余段继续、
`done` 照常输出；info 与 trace 两档日志的全部输出里都没有原文、模型输出和密钥。
不用 stop 序列，所以没有 stop 的 UTF-8 字节数边界用例。
"""

import json
import os
import subprocess
import sys
import threading
import urllib.request
from collections.abc import Iterator
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

import pytest

from app.contract.translate import stream_line_adapter
from tests.test_logging_privacy import (
    BACKEND_DIR,
    COURSE,
    LOG_CONFIG,
    _free_port,
    _wait_until_healthy,
)

MARKER = "SOURCE_MARKER_b7d0"
OUTPUT_MARKER = "OUTPUT_MARKER_5c1e"
API_KEY = "test-fake-key-KEYMARKER_0a9f"
TOKEN = "uvicorn-token"
FAIL_TRIGGER = "FAIL_UPSTREAM"
UPSTREAM_MODEL = "fake-upstream-0601"


class _FakeUpstream(BaseHTTPRequestHandler):
    def do_POST(self) -> None:
        body = self.rfile.read(int(self.headers["Content-Length"])).decode()
        if FAIL_TRIGGER in body:
            # 上游的错误体回显请求原文：网关不能把它带进日志
            self._send(500, {"error": {"message": f"echo {MARKER}"}})
            return
        content = json.dumps(
            {"translation": f"译文 {OUTPUT_MARKER}", "terms": []}, ensure_ascii=False
        )
        self._send(
            200,
            {
                "model": UPSTREAM_MODEL,
                "choices": [{"message": {"content": content}, "finish_reason": "stop"}],
                "usage": {"prompt_tokens": 50, "completion_tokens": 10},
            },
        )

    def _send(self, status: int, payload: dict[str, Any]) -> None:
        data = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *_: object) -> None:
        return None


@pytest.fixture
def upstream() -> Iterator[int]:
    server = ThreadingHTTPServer(("127.0.0.1", 0), _FakeUpstream)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield server.server_address[1]
    finally:
        server.shutdown()
        server.server_close()


def _translate(port: int) -> list[dict[str, Any]]:
    def seg(segment_id: str, text: str) -> dict[str, Any]:
        return {"id": segment_id, "text": text, "role": "BODY", "bindings": []}

    body = {
        "course": COURSE,
        "target_lang": "zh-CN",
        "segments": [
            seg("ok-1", f"A binary heap {MARKER}."),
            seg("fail", f"{FAIL_TRIGGER} {MARKER}."),
            seg("boom", f"Exploding {MARKER}."),
            seg("ok-2", f"A complete binary tree {MARKER}."),
        ],
    }
    request = urllib.request.Request(
        f"http://127.0.0.1:{port}/v1/translate",
        data=json.dumps(body).encode(),
        headers={"content-type": "application/json", "X-Duyu-Token": TOKEN},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        lines = [json.loads(line) for line in response.read().decode().splitlines()]
    for line in lines:
        stream_line_adapter.validate_python(line)
    return lines


@pytest.mark.parametrize("log_level", ["info", "trace"])
def test_real_translator_under_uvicorn(log_level: str, upstream: int, tmp_path: Path) -> None:
    port = _free_port()
    env = {
        **os.environ,
        "DUYU_BETA_TOKENS": TOKEN,
        "DEEPSEEK_API_KEY": API_KEY,
        "LLM_DEFAULT_MODEL": "fake-model",
        "DEEPSEEK_BASE_URL": f"http://127.0.0.1:{upstream}",
        "LLM_MAX_RETRIES": "0",
        "PYTHONUNBUFFERED": "1",
    }
    command = [
        sys.executable, "-m", "uvicorn", "--factory", "tests.fault_app:create_app",
        "--host", "127.0.0.1", "--port", str(port),
        "--log-config", LOG_CONFIG, "--log-level", log_level,
    ]  # fmt: skip
    log_path = tmp_path / "uvicorn.log"
    with log_path.open("wb") as log_file:
        proc = subprocess.Popen(
            command, cwd=BACKEND_DIR, env=env, stdout=log_file, stderr=subprocess.STDOUT
        )
        try:
            _wait_until_healthy(port, proc)
            lines = _translate(port)
        finally:
            proc.terminate()
            proc.wait(timeout=30)
    output = log_path.read_text(encoding="utf-8", errors="replace")

    assert [line["type"] for line in lines] == [
        "segment",
        "segment_error",
        "segment_error",
        "segment",
        "done",
    ]
    assert lines[0]["model_id"] == UPSTREAM_MODEL
    assert lines[0]["prompt_version"] == "translate.v1"
    assert lines[1]["code"] == "UPSTREAM_UNAVAILABLE"
    assert lines[2]["code"] == "UPSTREAM_UNAVAILABLE"
    assert lines[4]["usage"] == {"input_tokens": 100, "output_tokens": 20}
    assert "POST /v1/translate" in output  # 日志确实被捕获到了
    assert "llm_error" in output and "translate_unexpected" in output
    for secret in (MARKER, OUTPUT_MARKER, "KEYMARKER_0a9f"):
        assert secret not in output
