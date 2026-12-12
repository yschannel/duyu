# 文档索引

> agent 先读这一页，再**只打开和当前任务相关的文件**。新增、改名或删除 `docs/` 下的文件时，同步更新本页（`scripts/check-docs.py` 会检查）。
> 每行格式：路径 — 里面有什么 — 什么时候读。

## 每次都读（很短）
- `docs/memory/status.md` — 当前阶段、下一个节点、各阶段摘要（不放记录） — 每个任务开始时
- `docs/memory/status/` — 每个 PR 一个文件、一行记录（`YYYY-MM-DD-<本 PR 分支名>.md`，只放第一层），按文件名即日期排序 — 每个任务开始时，和 `status.md` 一起读
- `docs/handoffs/` — 交接记录，按日期命名 — 每个任务开始时读最近一份；接手中断的任务时读对应那份
- `docs/checks/` — 每周验收记录（健康报告 + 人工验收结果），按 ISO 周号命名 — 推荐下一步、做周检时读最近一份

## 按任务读

### 需求与计划
- `docs/plan/beta-0.1-scope.md` — Beta 0.1 的三档范围（必做 / 应做 / 可做）、非功能要求、不做清单 — 做任何功能前，确认它在当前档位内
- `docs/plan/beta-0.1-issues.md` — 一人版排期、每个 issue 的验收标准、依赖和工时 — 需要知道某个 issue 的上下游时
- `docs/plan/t-18-fade-ui.md` — T-18 渐隐阅读界面规格（C 版注音式：四层显示、层级条、密度滑杆、今天累了、长按浮层）和开工前待定点 — 做 T-18 或改渐隐界面时
- `docs/design/` — 界面草图（静态 HTML，浏览器打开即可；规则以对应规格文件为准） — 做 issue 里列了草图的界面任务时，只打开 issue 列出的那个文件
- `docs/plan/risks.md` — 风险与待验证假设，以及确认方式 — 做导入、纠错、隐私相关任务时
- `docs/plan/project-plan-v1.2.md` — 完整计划书（很长，约 8 万字节） — **默认不读**；只在 issue 明确引用某个章节时，用搜索定位到那一节再读

### 契约
- `docs/api/data-model.md` — 共享数据模型、哈希约定、缓存失效、渐隐接口、纠错传播步骤 — 改动 `core/model`、`core/database`、导入管线、纠错、渐隐时
- `docs/api/backend-api.md` — 后端接口、错误码、限额 — 改动后端接口或客户端网络层时
- `docs/api/schemas/` — 从后端 Pydantic 模型导出的 JSON Schema（CI 比对，不手改） — 改动接口模型时重新导出
- `docs/api/fixtures/` — 手写的接口黄金样例（请求、响应、NDJSON 流、错误），后端契约测试与 Android 单元测试共用 — 改动接口、客户端网络层或对着 mock 联调时

### 决策与经验
- `docs/adr/` — 架构决策，文件名即主题（`0002-solo-development.md` 说明为什么一人开发） — 想知道"为什么这样设计"时，按文件名挑着读
- `docs/memory/feature-map.md` — 每个功能的入口、代码位置、验证方式 — 改动或验证某个已有功能时
- `docs/memory/lessons.md` — 还没能自动化的教训 — 改动与某条教训相关的模块时（按表格第一列搜索）
- `docs/memory/glossary.md` — 项目名词 — 遇到不认识的项目术语时
- `docs/templates/` — 交接记录、给 Codex 的提示词（`CODEX-PROMPT.md`）、下一步推荐（`NEXT-STEP.md`）、每周验收（`WEEKLY-CHECK.md`）等模板 — 写交接、生成 Codex 提示词、推荐下一步、做周检时

### 给人看的（agent 一般不用读）
- `docs/workflow.md` — 人和 agent 的分工、日常循环、并行与会话、审查规则、每周验收
- `docs/research/` — 用户研究和技术实验的结果
- `docs/ai-logs/` — AI 交互记录归档
