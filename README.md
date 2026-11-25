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
| 当前进度 | `docs/memory/status.md` |

## 初始化（第一次 clone 后）

```bash
ln -s AGENTS.md CLAUDE.md                        # 让 Claude Code 读同一份规则
ln -s AGENTS.md android/CLAUDE.md                # 子目录同理（相对链接，指向同目录的 AGENTS.md）
ln -s AGENTS.md backend/CLAUDE.md
# Windows：用管理员 PowerShell 执行 New-Item -ItemType SymbolicLink，或开启开发者模式后再用 git 的 symlink 支持
# 如果软链接麻烦，也可以直接复制一份 CLAUDE.md，内容只写一行：@AGENTS.md
cp .env.example .env             # 填写密钥
python3 scripts/check-docs.py    # 仓库规则自检
```

可选：在仓库根目录建 `.anon-words`（已被 .gitignore 忽略），每行写一个不能出现在仓库里的词（学校名、真实姓名等），`check-docs.py` 会逐个文件检查。
