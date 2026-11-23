# 文档索引

> agent 先读这一页，再**只打开和当前任务相关的文件**。新增、改名或删除 `docs/` 下的文件时，同步更新本页。
> 每行格式：路径 — 里面有什么 — 什么时候读。

## 每次都读（很短）
- `docs/memory/status.md` — 当前阶段、最近完成的 issue — 每个任务开始时

## 按任务读

### 需求与计划
- `docs/plan/beta-0.1-scope.md` — Beta 0.1 的 10 个功能、验收标准、不做清单 — 做任何功能前，确认它在范围内
- `docs/plan/beta-0.1-issues.md` — 全部 issue 的负责人、验收标准、依赖 — 需要知道某个 issue 的上下游时
- `docs/plan/project-plan-v1.2.md` — 完整计划书（很长，约 8 万字节） — **默认不读**；只在 issue 明确引用某个章节时，用搜索定位到那一节再读

### 契约
- `docs/api/data-model.md` — 共享数据模型、哈希约定、缓存失效、渐隐接口、纠错传播步骤 — 改动 `core/model`、`core/database`、导入管线、纠错、渐隐时
- `docs/api/backend-api.md` — 后端接口、错误码、限额 — 改动后端接口或客户端网络层时

### 决策与经验
- `docs/adr/` — 架构决策，文件名即主题 — 想知道"为什么这样设计"时，按文件名挑着读
- `docs/memory/feature-map.md` — 旅程 A 每一步用户做什么、能看到什么、代码在哪、怎么验证 — 改动、实现或验证任何用户可见功能时
- `docs/memory/lessons.md` — 还没能自动化的教训 — 改动与某条教训相关的模块时（按表格第一列搜索）
- `docs/memory/glossary.md` — 项目名词 — 遇到不认识的项目术语时

### 操作手册
- `docs/playbooks/run-issue.md` — 处理一个 issue 的逐步操作（准备、复述计划、TDD、自证、记忆、开 PR） — 每次开始处理 issue 时

### 给人看的（agent 一般不用读）
- `docs/collaboration.md` — 两人的分工、审查和节奏
- `docs/research/` — 用户研究和技术实验的结果
- `docs/ai-logs/` — AI 交互记录归档
