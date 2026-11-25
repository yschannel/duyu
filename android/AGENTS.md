# android/AGENTS.md

> 在 `android/` 下工作时，本文件和根目录 `AGENTS.md` 一起生效；冲突时以本文件为准（只限 Android 的事）。

- 模块（ADR-0003 D6）：Gradle 模块只有 `app` 和 `core/{model,domain,database,network,designsystem}`；`course`、`reader`、`term` 是 `app` 里的独立包，不建 feature 模块。新增模块前先确认 issue 允许；模块在有代码的那个 issue 才建，不预建空模块或空目录。
- 依赖方向：`app` → `core/*`；`database`、`network` → `model`（可用 `domain` 的纯函数）；`domain` → `model`；`model` 不依赖任何模块。`model`、`domain` 是纯 Kotlin 模块。
- 读写数据只通过 `core/database` 的 DAO；跨表写入只通过它的事务写入类（`data-model.md` 第 6 节）。UI 层不直接碰 Room 或网络。
- 网络调用只通过 `core/network`；所有 AI 内容展示必须经过 `core/designsystem` 的 `AiLabel`。
- 渐隐层级只能调用 `core/domain/fade/decideFadeLevel`，不要在 UI 里自己判断。
- 改 Room 表结构必须同时：导出 schema、写迁移、写迁移测试（契约目录，先停下来问人）。
- 新页面必须有截图测试：手机、深色模式。
- 验证界面改动：Roborazzi 截图测试 + 手动操作截图附到 PR；T-29 落地后改为 `../scripts/verify-android.sh <流程名>`。
