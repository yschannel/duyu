# AGENTS.md — 渡语 Ferry

> 这是所有 AI 编程 agent（Claude Code、Codex、DeepSeek Harness 等）的共同规则。`CLAUDE.md` 是指向本文件的软链接。
> 每次开始任务：读完本文件 → 读 `docs/INDEX.md` → 读 `docs/memory/status.md` → **只打开 issue"参考"一栏列出的文件，以及 INDEX 中与任务相关的文件**。不要通读整个 `docs/`。
> 在 `android/` 或 `backend/` 下工作时，还要读该目录下的 `AGENTS.md`。

## 1. 项目是什么

渡语是一个 Android App：以"课程"为单位，帮大学生读懂外文教材，并让翻译随掌握程度逐步退场（渐隐）。
当前目标是 **Beta 0.1：读的闭环**（范围见 `docs/plan/beta-0.1-scope.md`），2027-01-10 冻结。
不在 Beta 0.1 范围内的功能，一律不要实现，哪怕"顺手"。

## 2. 仓库地图

| 目录 | 内容 | 负责人 |
|---|---|---|
| `android/` | Kotlin + Jetpack Compose 客户端 | 成员 B |
| `android/core/model/` | 共享数据模型（契约） | 共管，改动需成员 A 批准 |
| `android/core/database/` | Room 表结构与迁移 | 共管，改动需成员 A 批准 |
| `android/core/domain/fade/` | 渐隐策略（纯 Kotlin） | 成员 A |
| `backend/app/terms/`、`backend/app/translate/`、`backend/prompts/` | 术语引擎、约束翻译、提示词 | 成员 A |
| `backend/` 其余部分 | FastAPI 服务、网关基础设施、部署 | W1 成员 A 搭建，之后成员 B 维护 |
| `eval/` | 评测集与评测脚本 | 成员 A |
| `scripts/` | 验证脚本（`verify-android.sh`、`run-eval.py`） | 各自对应 |
| `docs/` | 需求、契约、ADR、记忆、计划 | 成员 A |

## 3. 常用命令

> 由 B-01、A-01 两个 issue 落地；命令变化时同步更新这里。

```bash
# Android
cd android && ./gradlew ktlintCheck detekt testDebugUnitTest assembleDebug
cd android && ./gradlew verifyRoborazziDebug        # 截图测试
./scripts/verify-android.sh journey-a               # 在模拟器上走旅程 A 并截图（B-11 之后可用）

# Backend
cd backend && uv run ruff check . && uv run pytest
cd backend && docker compose up                     # 本地起服务

# Eval
uv run scripts/run-eval.py --suite terms --baseline eval/baselines/latest.json
```

## 4. 每个任务的工作方式（必须遵守）

1. **复述**：用自己的话复述任务目标和验收标准；发现 issue 有歧义、与契约冲突、或超出 Beta 0.1 范围，**先停下来问**，不要猜。
2. **计划**：列出要改的文件和步骤，等人确认后再动手。
3. **先写失败的测试**，再写实现。
4. **只改 issue 允许的文件范围**。需要改共管目录（`core/model`、`core/database`、`docs/api/`）时，停下来说明原因，不要自行修改。
5. **自证**：运行第 3 节的相关命令；涉及界面的改动运行 `verify-android.sh` 并附截图；涉及提示词或模型的改动运行 `run-eval.py` 并附分数对比。
6. **开 PR**：按 `.github/pull_request_template.md` 填写，附上证据。没有证据的 PR 视为未完成。
7. **更新记忆**：任务完成后，在 `docs/memory/status.md` 更新一行；若新增了用户可见功能，更新 `docs/memory/feature-map.md`。

每一步的操作细节（命令、提交格式、PR 怎么填）见 `docs/playbooks/run-issue.md`。改动用户可见功能前，先在 `docs/memory/feature-map.md` 找到它的"用户能看到的结果"，那是不能改坏的东西。

## 5. 产品红线（任何代码都不能违反）

- **准确优先**：拿不准的 AI 输出必须标为疑点，不能静默给出。
- **AI 标识**：所有 AI 生成的内容在界面上都必须经过 `AiLabel` 组件展示。
- **可核查**：每条译文都带术语使用声明、模型 ID 和提示词版本。
- **隐私**：学习者模型只在端侧计算；用户资料不用于训练；日志不记录用户原文全文。
- **学术诚信**：不实现"凭空生成文章 / 作业"类能力。
- **公式和变量名不翻译**。

## 6. 工程规则

### 通用
- 禁止在代码、配置、测试数据中写入任何密钥。密钥只从环境变量读取；示例值放 `.env.example`。
- 禁止新增第三方依赖，除非 issue 明确允许；需要时在 PR 中说明理由。
- 禁止在代码、注释、提交信息、测试数据中出现学校名称或成员真实姓名（大赛匿名评审要求）。
- 不写解释"这里有 bug 先绕过"之类的注释来掩盖问题；遇到问题就报告。

### Android（Kotlin）
- 单 Activity；UDF / MVI：`State` + `Intent`（用户事件）+ `ViewModel`；Hilt 注入；Coroutines / Flow。
- `core/model` 和 `core/domain` 是纯 Kotlin，不得依赖 Android SDK。
- 所有 UI 文案放资源文件；所有页面按"窗口尺寸可变"设计（手机 + 平板）。
- 新页面必须有 Compose 截图测试（手机、平板、深色模式各一张）。

### Backend（Python）
- Python 3.12、FastAPI、Pydantic v2、全部类型标注；`ruff` 格式化与检查。
- 请求和响应模型必须与 `docs/api/backend-api.md` 一致；改契约先改文档。
- 所有大模型调用都经过 `app/llm/gateway.py`，不允许在业务代码里直接调用供应商 SDK。
- 提示词放 `backend/prompts/`，文件名带版本号（如 `translate.v3.md`），修改提示词就升版本号。

### 测试
- 领域层覆盖率 ≥ 70%；纠错传播、渐隐策略、规则校验器 ≥ 90%。
- 测试验证行为，不要照抄实现；优先表驱动测试。
- 提示词或模型改动：核心评测指标下降超过 1 个百分点，不得合并。

## 7. 评测集纪律

- `eval/benchmark/` 是测试集，**只能用来测，不能用来调提示词**；调优用 `eval/dev/`。
- 不要读取测试集答案来"修"提示词。

## 8. 记忆文件的写法

- `docs/memory/status.md`：只保留当前阶段，最多 30 行；阶段结束时压缩成一行摘要。
- `docs/memory/lessons.md`：最多 20 条。一条教训能变成 lint、测试或本文件的规则时，变过去，然后从这里删掉。
- 本文件（根目录 `AGENTS.md`）不超过 200 行；子目录的 `AGENTS.md` 不超过 40 行。
- 新增文档时，在 `docs/INDEX.md` 加一行：路径 — 内容 — 什么时候读。
- 文件名要能看出主题（如 `adr/0003-translation-cache-key.md`），方便直接按文件名搜索。

### 两人并行时的记忆规则
- **记忆更新和代码放在同一个 PR 里**，跟代码一起审查、一起合并，不单独提交记忆改动。
- `status.md`、`lessons.md`、`feature-map.md` **只在末尾追加新行**，不改别人写的行，不重新排序（这三个文件配置了 git union 合并，追加不会冲突）。
- 需要修改或删除已有的行，只在"记忆修剪"时由成员 A 统一做。
- `AGENTS.md`、`docs/INDEX.md`、`docs/api/`、`docs/adr/` 只有成员 A 改（见 CODEOWNERS）；成员 B 的 agent 需要改时，在 PR 描述里提出建议，不要直接改。
- 开始任务和提 PR 前，先 `git pull --rebase origin main`，读到最新的记忆再动手。
- rebase 后发现记忆文件里有重复或矛盾的行，保留双方内容，在 PR 描述里指出，由人决定。

## 9. 遇到这些情况，停下来问人

- 需求有歧义，或和 `docs/` 中的内容矛盾；
- 需要改共管目录或接口契约；
- 需要新增依赖或改变架构；
- 连续两次修复同一个失败测试都没成功。
