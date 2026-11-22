# backend/AGENTS.md

> 在 `backend/` 下工作时，本文件和根目录 `AGENTS.md` 一起生效；冲突时以本文件为准（只限后端的事）。

- 接口以 `docs/api/backend-api.md` 为准；契约测试在 `tests/contract/`，改接口必须先改文档。
- 大模型调用只能通过 `app/llm/gateway.py`。
- 提示词在 `prompts/`，文件名带版本号；改提示词就升版本号，并跑 `uv run ../scripts/run-eval.py` 附上报告。
- 调提示词只能看 `../eval/dev/`，不能看 `../eval/benchmark/`。
- 日志不记录用户原文全文，只记段落 ID、长度、耗时、token 数。
