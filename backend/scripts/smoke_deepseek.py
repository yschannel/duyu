"""手动运行的 DeepSeek 真实调用冒烟脚本（不进 CI）。

用法（在 backend/ 下，密钥只从环境变量读取）：

    $env:DEEPSEEK_API_KEY = "..."; $env:LLM_DEFAULT_MODEL = "deepseek-chat"
    uv run python -m scripts.smoke_deepseek

同一请求调用两次：第一次打到上游，第二次应命中进程内缓存。
输出只含模型、token、耗时、缓存键前缀和译文前 40 字，不打印密钥和请求原文。
输入是接口文档里的公开示例句，不是用户数据；也不是产品提示词（产品提示词在 prompts/）。
"""

import asyncio
import sys
import time

from app.config import Settings
from app.llm.errors import LlmError
from app.llm.gateway import create_gateway
from app.llm.types import LlmRequest, Message, SamplingParams

SAMPLE = "A binary heap is a complete binary tree that satisfies the heap order."


def _build_request(model_id: str) -> LlmRequest:
    return LlmRequest(
        model_id=model_id,
        messages=(
            Message(role="system", content="Translate into Simplified Chinese. Output only."),
            Message(role="user", content=SAMPLE),
        ),
        params=SamplingParams(temperature=0.0, max_tokens=128),
    )


async def _run(settings: Settings) -> int:
    gateway = create_gateway(settings)
    request = _build_request(settings.llm_default_model)
    try:
        for label in ("first", "second"):
            started = time.monotonic()
            result = await gateway.complete(request)
            print(
                f"[{label}] provider={result.provider} model={result.model_id} "
                f"cached={result.cached} key={result.cache_key[:12]} "
                f"input_tokens={result.usage.input_tokens} "
                f"output_tokens={result.usage.output_tokens} "
                f"latency_ms={(time.monotonic() - started) * 1000:.0f} "
                f"finish={result.finish_reason} text={result.text[:40]!r}"
            )
        total = gateway.meter.total
        print(f"[meter] input_tokens={total.input_tokens} output_tokens={total.output_tokens}")
    except LlmError as exc:
        print(f"[error] code={exc.code} message={exc.message}")
        return 1
    finally:
        await gateway.aclose()
    return 0


def main() -> int:
    settings = Settings()
    missing = [
        name
        for name, value in (
            ("DEEPSEEK_API_KEY", settings.deepseek_api_key.get_secret_value()),
            ("LLM_DEFAULT_MODEL", settings.llm_default_model),
        )
        if not value
    ]
    if missing:
        print(f"缺少环境变量：{', '.join(missing)}", file=sys.stderr)
        return 2
    return asyncio.run(_run(settings))


if __name__ == "__main__":
    sys.exit(main())
