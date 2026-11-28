# 接口黄金样例

手写的固定预期（`backend-api.md` 第 0 节，ADR-0003 D3），后端契约测试和 Android 单元测试共用。改接口时与 `backend-api.md`、`../schemas/` 在同一个文档 PR 里一起改。

| 文件 | 模型 | 用法 |
|---|---|---|
| `terms-extract/request.json` → `response.json` | `ExtractRequest` / `ExtractResponse` | mock 对这份请求的响应必须与 `response.json` 一致 |
| `translate/request.json` → `stream.ndjson` | `TranslateRequest` / 每行 `StreamLine` | mock 的 NDJSON 流必须与 `stream.ndjson` 逐行一致（第三段含 `MOCK_CONTENT_BLOCKED`，演示 `segment_error`） |
| `translate/stream-with-flags.ndjson` | 每行 `StreamLine` | 只用于解析：演示 `flags` 的两种形状（有、无译文区间）和 `matched: false`；mock 不产出疑点 |
| `errors/*.json` | `ErrorResponse` | 各错误码的响应体；HTTP 状态见 `backend-api.md` 第 0 节，`RATE_LIMITED` 另带 `Retry-After` 头（整数秒，向上取整） |

- 所有偏移是 UTF-16 码元、左闭右开。第二段含补充平面字符 𝑥（U+1D465，占 2 个码元），它之后的偏移比码点下标大 1 或 2。
- mock 的规则：抽取按内置小词表整词匹配（不分大小写）；翻译输出 `〔模拟译文〕` + 原文，每个绑定一条 `matched: true`，`flags` 为空，`confidence` 0.9；原文含 `MOCK_CONTENT_BLOCKED` 时该段输出 `segment_error`。`model_id` 为 `mock`，`prompt_version` 为 `extract.mock` / `translate.mock`。
