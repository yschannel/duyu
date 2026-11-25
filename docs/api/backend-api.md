# 后端接口契约 v1

> 改接口的流程同 `data-model.md`：先改本文件 → 记 ADR → 人审阅合并这个文档 PR → 改代码。
> 字段命名：JSON 一律 snake_case；客户端用 kotlinx.serialization 的 `@SerialName` 映射。

## 0. 通用约定

- Base URL：`https://<server>/v1`
- 鉴权：Beta 阶段使用内测令牌，请求头 `X-Duyu-Token: <token>`；令牌由服务端配置，按试用者分发。
- 请求体：`application/json`；流式响应：`application/x-ndjson`（每行一个 JSON 对象）。
- 错误响应（非流式）：

```json
{ "error": { "code": "UPSTREAM_UNAVAILABLE", "message": "模型服务暂时不可用" } }
```

| code | HTTP | 客户端处理 |
|---|---|---|
| `BAD_REQUEST` | 400 | 记录日志，不重试 |
| `UNAUTHORIZED` | 401 | 提示令牌无效 |
| `RATE_LIMITED` | 429 | 按 `Retry-After` 退避重试 |
| `CONTENT_BLOCKED` | 422 | 该段显示原文，标注"无法翻译该段" |
| `UPSTREAM_UNAVAILABLE` | 503 | 切换离线降级 |

- 公共对象 `CourseContext`：

```json
{
  "course_name": "数据结构",
  "subject": "CS",
  "textbook": "Data Structures and Algorithm Analysis in C",
  "syllabus_keywords": ["线性表", "树", "堆", "图", "排序"]
}
```

## 1. `GET /v1/health`

返回 `{"status": "ok", "version": "<git sha>"}`。

## 2. `POST /v1/terms/extract`：术语抽取与义项选择

请求：

```json
{
  "course": { "...": "CourseContext" },
  "segments": [ { "id": "a1b2c3d4e5f60718", "text": "A binary heap is a complete binary tree ...", "role": "BODY" } ]
}
```

响应：

```json
{
  "terms": [
    {
      "lemma": "binary heap",
      "occurrences": [ { "segment_id": "a1b2c3d4e5f60718", "start": 2, "end": 13, "surface": "binary heap" } ],
      "senses": [
        { "subject_tag": "ds", "translation": "二叉堆", "gloss": "满足堆序性质的完全二叉树，常用于实现优先队列", "authority": "STANDARD" }
      ],
      "chosen_sense_index": 0,
      "confidence": 0.93
    }
  ],
  "model_id": "deepseek-xxx",
  "prompt_version": "extract.v1"
}
```

- 每次最多 40 个段落；客户端按阅读顺序分批调用。
- 服务端先查学科种子词库（`authority = STANDARD`），词库没有的才由模型给出（`authority = MODEL`）。

## 3. `POST /v1/translate`：术语约束翻译（流式）

请求：

```json
{
  "course": { "...": "CourseContext" },
  "target_lang": "zh-CN",
  "segments": [
    {
      "id": "a1b2c3d4e5f60718",
      "text": "A binary heap is a complete binary tree that satisfies the heap order.",
      "role": "BODY",
      "bindings": [
        { "term_id": "t_19", "source": "binary heap", "start": 2, "end": 13, "translation": "二叉堆", "authority": "STANDARD" }
      ]
    }
  ]
}
```

响应（NDJSON，每完成一段输出一行，顺序与请求一致）：

```json
{"type":"segment","segment_id":"a1b2c3d4e5f60718","text":"二叉堆是一棵满足堆序性质的完全二叉树。","term_usage":[{"term_id":"t_19","source":"binary heap","used_translation":"二叉堆","matched":true}],"flags":[],"confidence":0.91,"model_id":"deepseek-xxx","prompt_version":"translate.v1"}
{"type":"done","usage":{"input_tokens":812,"output_tokens":240},"cached_segments":0}
```

- 每次最多 20 个段落；视口内段落优先单独发一次请求。
- `flags` 的结构同 `data-model.md` 中的 `SuspectFlag`（snake_case）。规则校验（数字、单位、否定词、情态词、比较关系、公式）**在服务端完成**，客户端直接展示。
- `term_usage.matched = false` 时，服务端先尝试自动修复一次；修复失败则输出 `TERM_MISMATCH` 疑点。
- 服务端缓存键：`(segment_text 的哈希, bindings 的指纹, prompt_version, model_id)`。
- 某段失败时输出 `{"type":"segment_error","segment_id":"...","code":"CONTENT_BLOCKED"}`，其余段落继续。

## 4. `POST /v1/explain`：段落讲解 / 拆句

请求：`{ "course": {...}, "segment": { "id": "...", "text": "...", "role": "BODY" }, "mode": "EXPLAIN" | "SYNTAX" }`

响应：`{ "content_md": "...", "model_id": "...", "prompt_version": "explain.v1" }`
- `EXPLAIN`：用中文解释这段话在讲什么，保留术语原文。
- `SYNTAX`：拆出主干和从句，逐层标注。

## 5. 离线降级（客户端，无接口）

服务不可用时：用本地种子词库和已有术语表，把段落中的术语替换为"原文（译名）"，整段显示原文，标注"离线"。

## 6. 服务端限额

- 每个令牌每分钟 60 次请求；每周 40 万 token（计划书 3.1.3 的预算护栏）。
- 超出后返回 `RATE_LIMITED`。
