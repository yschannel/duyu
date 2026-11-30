# 渡语 Ferry

会逐渐退场的 AI 学科语言伙伴。渡你过河，然后放手。

| 想了解 | 看这里 |
|---|---|
| agent 的规则 | `AGENTS.md`（以及 `android/`、`backend/` 下的 `AGENTS.md`） |
| 所有文档的索引 | `docs/INDEX.md` |
| 一人开发工作流 | `docs/workflow.md` |
| Beta 0.1 做什么（三档） | `docs/plan/beta-0.1-scope.md` |
| 任务清单与排期 | `docs/plan/beta-0.1-issues.md` |
| 交接记录 | `docs/handoffs/` |
| 数据模型与接口契约 | `docs/api/` |
| 架构决策 | `docs/adr/` |
| 当前进度 | `docs/memory/status.md`（阶段）+ `docs/memory/status/`（每个 PR 一行） |

## 初始化（第一次 clone 后）

`CLAUDE.md`、`android/CLAUDE.md`、`backend/CLAUDE.md` 已经提交在仓库里，内容只有一行 `@AGENTS.md`，Claude Code 会读到同目录的 `AGENTS.md`；Codex 直接读 `AGENTS.md`。不需要建软链接（`check-docs.py` 也要求它们是单行指针文件）。

```bash
cp .env.example .env             # 填写密钥
python3 scripts/check-docs.py    # 仓库规则自检
```

可选：在仓库根目录建 `.anon-words`（已被 .gitignore 忽略），每行写一个不能出现在仓库里的词（学校名、真实姓名等），**必须存成 UTF-8**（GBK 保存的中文有时恰好也能按 UTF-8 读出来，脚本无法发现，只会静默漏检），`check-docs.py` 会逐个文件检查。
