# ADR-0001：技术栈与仓库结构

- **日期**：2026-11-22
- **状态**：已采纳（2026-11-25 随 ADR-0002 确认；团队规模改为一人，见 ADR-0002）

## 背景
原为两人团队（现改为一人，见 ADR-0002），实现主要由 AI agent 完成；竞赛周期到 2027-05。需要一套两人能维护、agent 熟悉、能快速出可运行版本的技术栈。

## 决定
1. **单仓库（monorepo）**：`android/`、`backend/`、`eval/`、`docs/`、`scripts/` 放在一起，agent 一次就能看到契约和两端代码。
2. **客户端**：Kotlin 2.x、Jetpack Compose、Material 3 Adaptive、Hilt、Room、Coroutines / Flow；minSdk 29，targetSdk 37。截图测试用 Roborazzi，UI 流程验证用 Maestro。
3. **后端**：Python 3.12 + FastAPI 单体，uv 管理依赖，Docker Compose 部署在一台云服务器；PostgreSQL 在 Beta 0.5 引入（Beta 0.1 后端无状态，只做翻译代理和缓存）。
4. **模型**：云端调用国内大模型 API，先接 DeepSeek；所有调用经过网关，可替换供应商。
5. **端侧大模型**：不进 Beta 0.1，作为预研项（计划书 K8）。

## 后果
- 优点：两端都有成熟生态；agent 对这些技术的掌握最好；后端运维量极小。
- 代价：Beta 0.1 没有账号和同步；后端无状态意味着服务端缓存重启即失效（可接受）。
