# 当前状态

> 每完成一个 issue 更新一行；只保留当前阶段，阶段结束时把上一阶段压缩成一行摘要。

**阶段**：第 1 周 规则与骨架（11/25 – 11/30，一人开发）　**下一个节点**：G1 检查点（12/14）

| 日期       | issue | 状态   | 备注                        |
| ---------- | ----- | ------ | --------------------------- |
| 2026-11-22 | A-00  | 进行中 | 规则与契约初稿待成员 A 审定 |
| 2026-11-22 | A-00  | 完成   | 规则与契约审定，仓库已建立  |
| 2026-11-25 | T-01  | 已实现 | 改为一人开发：规则、三档范围、一人排期、交接与状态规则（ADR-0002），待本人审阅合并 |
| 2026-11-25 | T-01  | 已实现 | 按 Codex 审查修改：契约、冷启动、G1、检查脚本等 13 条，必做约 113 小时 |
| 2026-11-25 | T-01  | 已实现 | Codex 复核后修改：段落 ID 版本编码、纠错绑定更新与撤销、手动密度上限、绑定置信度入参、T-07 门槛、INDEX 例外、检查脚本三处 |
| 2026-11-25 | T-01  | 已实现 | Codex 第三轮复核后：纠错改为快照还原，译文可用性统一按指纹判断，置信度档位进指纹 |
| 2026-11-25 | T-01  | 已实现 | Codex 第四轮复核后：段落 ID 带课程，指纹带绑定位置，补 T-20 用例 |
| 2026-11-25 | T-01  | 已验收 | PR #14 合并；交接记录与 Codex 提示词模板入库，网页会话中的约定同步到仓库 |
| 2026-11-25 | 返工排查 | 已实现 | 按 Codex 返工风险排查定 D1–D8：身份与唯一键、落库与事务、契约样例、UTF-16 偏移、Android 模块、时间与阅读日、网关缓存键（ADR-0003），待本人审阅合并 |
| 2026-11-25 | 返工排查 | 已实现 | Codex 第一轮审查后：迟到绑定并入纠错快照、新绑定置信度按来源三分、抽取提交已抽取即跳过、续跑未完成段落、Sense 不单独删除（D9、D10） |
| 2026-11-25 | 返工排查 | 已实现 | Codex 第二轮审查后：新绑定置信度规则改为"用户纠错选定"优先，消除与迟到绑定快照的冲突 |
| 2026-11-26 | 返工排查 | 已实现 | Codex 第三轮审查后：迟到绑定在链首的基线置信度按纠错生效前的状态计算 |
| 2026-11-25 | T-02  | 已测试 | 后端骨架：FastAPI + `/v1/health` + 环境变量配置 + Compose + CI；本地 pytest 15 条、ruff、check-docs 通过，compose 冒烟在 CI 中跑 |
| 2026-11-26 | T-01  | 已实现 | 改为 agent 推进、人放行：下一步推荐（NEXT-STEP）、每周验收（WEEKLY-CHECK）、workflow 重写 |
| 2026-11-26 | 返工排查 | 已验收 | PR #18 合并（bdd2c17）：ADR-0003 D1–D10 写入契约，经 Codex 四轮审查，CI 通过；T-03 至 T-06 可开工 |
| 2026-11-26 | 周检模板 | 已实现 | 推荐下周任务前，结合仓库和人工验收复核关键假设；需要提前验证时给出试验与调序建议，由人拍板 |
| 2026-11-26 | T-02 | 已验收 | PR #17 合并；实际 4 小时（估 4） |
| 2026-11-26 | T-03 | 已测试 | 大模型网关：DeepSeek 适配器、超时、重试（429 按 Retry-After）、进程内 LRU 缓存、token 计量、日志不含原文；pytest 100 条、ruff、check-docs 通过；真实调用冒烟待本人带密钥运行 |
| 2026-11-26 | T-03 | 已测试 | Codex 第一轮审查后：上游 model、usage 严格校验（不合法不进日志、计量、缓存）；Retry-After asctime 按 UTC；最终 RATE_LIMITED 带 retry_after；repr 隐藏原文；采样参数数值归一；pytest 132 条通过 |
| 2026-11-26 | T-03 | 已测试 | Codex 第二轮审查后：日志改为只记本方掌握的值（不记上游返回的任何字符串）；采样参数构造时校验并归一；Retry-After 封顶一天；pytest 173 条通过 |
| 2026-11-26 | T-03 | 已测试 | Codex 第三轮审查后：httpx/httpcore 日志压到 WARNING（防上游 reason phrase 泄露），Retry-After 按有效位数封顶；pytest 180 条通过 |
| 2026-11-26 | T-03 | 已测试 | Codex 第四轮复核（20067cc）：可以合并，无阻塞；3 条后续改进转入 T-06 用例（真实 Uvicorn 日志配置下的隐私断言、logger 级别的进程级影响、stop 字节上限） |
| 2026-11-26 | T-03 | 已验收 | PR #24 合并；实际 3 小时（估 5），含 Codex 四轮审查 |
| 2026-11-26 | T-04 | 已测试 | Android 骨架：只建 `app` 模块，Hilt + Compose + Material 3，占位页手机浅色/深色 Roborazzi 基准图入库；ktlint、detekt（函数 ≤60、文件 ≤400，边界样例验证）、单元测试、assembleDebug、verifyRoborazziDebug 本地通过；CI 加 android 工作流和 gitleaks；本地需 JDK 21（detekt 1.23.8 不支持 JDK 26） |
| 2026-11-26 | T-04 | 已测试 | Codex 第一轮：可以合并，无阻塞；顺手处理 4 条后续改进：清掉 wrapper 配置末尾误写入的 301 HTML，detekt 扫整个 src（含以后的源集），文件 400 行检查覆盖模块和根目录的 Gradle 脚本，build job 声明只读权限；补"改文案则 verify 失败"证据 |
| 2026-11-27 | T-04 | 已验收 | PR #27 合并；实际 3 小时（估 6），含 Codex 一轮审查 |
| 2026-11-27 | 排期 | 已实现 | 本人决定：T-05 拆成 T-05a（#29，5 h）/ T-05b（#30，4 h），必做合计 116 h；T-07 提前，与 T-05a 并行（替代按规则算出的并行候选 T-06），尽早解锁 T-08 标注 |
| 2026-11-27 | 契约 | 已实现 | T-05a 计划阶段发现：`TermBinding.senseId` 用 RESTRICT 时删除课程随建表顺序失败（SQLite 复现），改为 NO ACTION + 延迟检查（D12）；`lemmaKey` 空白按 `Char.isWhitespace()`（D11）；待本人审阅合并后开工 T-05a |
| 2026-11-27 | T-05a | 已测试 | `core/model`（纯 Kotlin JVM）+ `core/database`（Room 2.8.5 v1，11 张表，schema 导出）；导入事务、外键（级联 / RESTRICT / SET NULL / 延迟检查）、JSON 列、映射往返、schema v1 校验；跨表写入统一走 `writeTransaction`（提交前 `foreign_key_check`：SQLite 延迟外键 COMMIT 失败后事务不回滚）；单元测试 42 条 + ktlint、detekt、assembleDebug、verifyRoborazziDebug、check-docs 本地通过 |
| 2026-11-27 | T-05a | 已测试 | Codex 第一轮后：延迟外键表（term、sense、term_binding）的 DAO 写入改为 internal，只能经 `writeTransaction`（模块外调用编译失败，已验证）；可空 REAL 列（BBox、stability、difficulty）拒绝 NaN / 无穷大（SQLite 把 NaN 存成 NULL）；补悬空 sense.termId、binding.senseId 用例；单元测试 46 条通过 |
| 2026-11-27 | T-05a | 已测试 | Codex 第二轮后（同类问题第二次，按规则改设计）：可空 REAL 列的不变式（有限值、BBox 全有或全无）移进 `SegmentEntity` / `MasteryEntity` 的 init，直接交给 DAO 的实体也构造不出来；删掉映射层的重复检查；单元测试 48 条通过 |
