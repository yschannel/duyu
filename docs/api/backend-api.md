# 后端接口契约 v1

> 改接口的流程同 `data-model.md`：先改本文件 → 记 ADR → 人审阅合并这个文档 PR → 改代码。
> 字段命名：JSON 一律 snake_case；客户端用 kotlinx.serialization 的 `@SerialName` 映射。

## 0. 通用约定

- Base URL：`https://<server>/v1`
- 鉴权：Beta 阶段使用内测令牌，请求头 `X-Duyu-Token: <token>`；令牌由服务端配置，按试用者分发。
- 请求体：`application/json`；流式响应：`application/x-ndjson`（每行一个 JSON 对象）。
- **偏移与文本**（ADR-0003 D5）：接口里所有偏移字段（`occurrences[].start/end`、`bindings[].start/end`、`flags[].source_start/source_end/target_start/target_end`）都是 **UTF-16 码元偏移，左闭右开**，与 `data-model.md` 第 1 节相同。服务端收到的 `text` 原样使用，不做 Unicode 规范化、不改空白。Python 内部按码点处理，**只在 HTTP 边界转换**：收到请求时把 UTF-16 偏移转成码点、发出响应前转回，转换统一由 `backend/app/text/offsets.py` 完成，业务代码不自行换算。
- **契约的机器可读形式**（ADR-0003 D3）：本文件是人读的契约；机器校验用两样东西，都提交进仓库：
  - `docs/api/schemas/`：从后端 Pydantic 模型导出的 JSON Schema。CI 重新导出并与仓库里的版本比较，不一致就失败——改模型必须连同导出结果一起提交，变化在 PR diff 里可见。
  - `docs/api/fixtures/`：手写的黄金样例（请求、响应、NDJSON 流、错误），**独立于实现固定预期**。后端契约测试：样例能被模型解析，mock 输出与样例一致；Android 单元测试用 kotlinx.serialization 反序列化同一组样例，不引入 Schema 校验库。样例里至少有一段含补充平面字符的文本，用来固定偏移单位。
  - 由 T-06 建立；改接口时，本文件、Schema、样例在同一个文档 PR 里一起改。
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
| `UPSTREAM_UNAVAILABLE` | 503 | 见第 5 节的离线处理 |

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

- 每次最多 40 个段落；客户端按阅读顺序分批调用。每批结果的入库方式见 `data-model.md` 第 6 节。
- 同一批里段落 `id` 必须互不相同（ADR-0003 D14）。响应里的出现位置按 `segment_id` 对应原文，`id` 重复时偏移无法确定，整批返回 `BAD_REQUEST`。
- 响应不带术语和义项的 ID：客户端按 `data-model.md` 第 1 节的业务唯一键（`lemma` → `lemmaKey`；`subject_tag` + `translation`）合并到本课已有的术语，本课已有的术语沿用本课当前选择的义项；写入绑定的 `confidence` 按 `data-model.md` 第 1 节"新绑定的 `confidence`"的三种情况确定，不直接照搬响应里的值。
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
        { "term_id": "t_19", "source": "binary heap", "start": 2, "end": 13, "translation": "二叉堆", "authority": "STANDARD", "confidence": 0.93 }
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
- `flags` 的结构同 `data-model.md` 中的 `SuspectFlag`（snake_case），字段和 `SuspectKind` 枚举在所有档位都保留；客户端对任何 `kind` 都要能展示。各档位服务端实际产出哪些 `kind`：

  | 档位 | 服务端产出的 `kind` |
  |---|---|
  | 必做 | `LOW_CONFIDENCE_TERM`、`TERM_MISMATCH`（规则见表下） |
  | 应做（T-24） | 再加 `NUMBER`、`UNIT` |
  | 可做 | 再加 `NEGATION`、`MODAL`、`COMPARISON`、`FORMULA_ALTERED` |

  规则校验**在服务端完成**，客户端直接展示。必做档的两条规则：
  - `LOW_CONFIDENCE_TERM`：请求里某个绑定的 `confidence`（客户端存在 `TermBinding.confidence`，来源见 `data-model.md` 第 1 节和第 5 节：抽取时按三种情况确定，用户纠错确认后为 1.0）低于 `LOW_CONFIDENCE_THRESHOLD`（固定 0.6，与 `data-model.md` 第 3 节是同一个常量）时，对该绑定的原文区间输出一条。由 T-21 实现并验收。
  - `TERM_MISMATCH`：见下一条。由 T-09 实现并验收。
- `term_usage.matched = false` 时，服务端先尝试自动修复一次；修复失败则输出 `TERM_MISMATCH` 疑点。
- **模型调用粒度**：一次请求里的每个段落**单独调用一次模型**（`TERM_MISMATCH` 的自动修复是该段的第二次调用）。批里有哪些段落、顺序如何，不影响任何一段的结果和缓存。
- **服务端缓存键**（ADR-0003 D8）：由网关 `app/llm/gateway.py` 统一计算，= `sha256(供应商, model_id, 渲染后的完整 messages, 采样参数)`；业务代码不另拼缓存键。推论：凡是进了提示词的输入（段落原文、`role`、`CourseContext`、`target_lang`、绑定的 `term_id` / `translation` / 起止位置、`prompt_version` 对应的模板）都自动参与缓存键，同一段落在两门课里语境不同就不会互相复用。
  - **`confidence` 不渲染进翻译提示词**（只用于规则类疑点）。所以只改 `confidence` 时提示词不变、缓存照常命中。
  - `/v1/terms/extract` 同样走网关缓存，按整批渲染后的输入计算；批的组成变了就不命中，Beta 0.1 接受。
- 服务端缓存只存模型产出（`text`、`term_usage`、`TERM_MISMATCH` 修复的结果）。规则类疑点（`LOW_CONFIDENCE_TERM`，以及应做、可做档的数字、单位等校验）**每次响应都按本次请求重新计算**，缓存命中也一样。所以同一段只改 `confidence` 再请求，命中缓存也会得到正确的疑点。
- 某段失败时输出 `{"type":"segment_error","segment_id":"...","code":"CONTENT_BLOCKED"}`，其余段落继续。

## 4. `POST /v1/explain`：段落讲解 / 拆句

请求：`{ "course": {...}, "segment": { "id": "...", "text": "...", "role": "BODY" }, "mode": "EXPLAIN" | "SYNTAX" }`

响应：`{ "content_md": "...", "model_id": "...", "prompt_version": "explain.v1" }`
- `EXPLAIN`：用中文解释这段话在讲什么，保留术语原文。
- `SYNTAX`：拆出主干和从句，逐层标注。

## 5. 离线降级（客户端，无接口）

服务不可用（网络断开或收到 `UPSTREAM_UNAVAILABLE`）时：

- **必做**：已有缓存译文的段落照常显示缓存译文；没有缓存的段落显示原文，并在段落旁标注"暂时无法翻译"。恢复后视口内段落自动重新请求。
- **应做（T-25）**：没有缓存的段落改用本地种子词库和已有术语表，把术语替换为"原文（译名）"，整段显示原文，标注"离线"。

## 6. 服务端限额

- 每个令牌每分钟 60 次请求；每周 40 万 token（计划书 3.1.3 的预算护栏）。
- 超出后返回 `RATE_LIMITED`。
