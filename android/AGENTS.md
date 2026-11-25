# android/AGENTS.md

> 在 `android/` 下工作时，本文件和根目录 `AGENTS.md` 一起生效；冲突时以本文件为准（只限 Android 的事）。

- 模块结构见计划书 2.1.3；新增模块前先确认 issue 允许。只建当前档位用得到的模块，不预建空模块或空目录。
- 读写数据只通过 `core/database` 的 DAO；UI 层不直接碰 Room 或网络。
- 网络调用只通过 `core/network`；所有 AI 内容展示必须经过 `core/designsystem` 的 `AiLabel`。
- 渐隐层级只能调用 `core/domain/fade/decideFadeLevel`，不要在 UI 里自己判断。
- 改 Room 表结构必须同时：导出 schema、写迁移、写迁移测试（契约目录，先停下来问人）。
- 新页面必须有截图测试：手机、深色模式。
- 验证界面改动：Roborazzi 截图测试 + 手动操作截图附到 PR；T-29 落地后改为 `../scripts/verify-android.sh <流程名>`。
