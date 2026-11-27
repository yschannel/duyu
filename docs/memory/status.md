# 当前状态

> 每完成一个 issue 更新一行；只保留当前阶段，阶段结束时把上一阶段压缩成一行摘要。

**阶段**：第 1 周 规则与骨架（11/25 – 11/30，一人开发）　**下一个节点**：G1 检查点（12/14）

**上一阶段（11/22，规则初稿）**：A-00 规则与契约审定，仓库建立。

| 日期       | issue | 状态   | 备注                        |
| ---------- | ----- | ------ | --------------------------- |
| 2026-11-25 | T-01 | 已验收 | 改为一人开发（ADR-0002）：规则、三档范围、一人排期、交接与状态规则；经 Codex 四轮复核（段落 ID 带课程与版本、译文可用性按指纹判断、纠错改为快照还原、T-07 门槛、INDEX 例外等）；PR #14 合并，交接记录与 Codex 提示词模板入库 |
| 2026-11-26 | 返工排查 | 已验收 | ADR-0003 D1–D10 写入契约（身份与唯一键、落库与事务、契约样例、UTF-16 偏移、Android 模块、时间与阅读日、网关缓存键、迟到绑定并入纠错快照、新绑定置信度规则）；经 Codex 四轮审查，PR #18 合并（bdd2c17）；T-03 至 T-06 可开工 |
| 2026-11-26 | T-02 | 已验收 | 后端骨架：FastAPI + `/v1/health` + 环境变量配置 + Compose + CI；PR #17 合并；实际 4 小时（估 4） |
| 2026-11-26 | T-01  | 已实现 | 改为 agent 推进、人放行：下一步推荐（NEXT-STEP）、每周验收（WEEKLY-CHECK）、workflow 重写 |
| 2026-11-26 | 周检模板 | 已实现 | 推荐下周任务前，结合仓库和人工验收复核关键假设；需要提前验证时给出试验与调序建议，由人拍板 |
| 2026-11-26 | T-02 | 已验收 | PR #17 合并；实际 4 小时（估 4） |
| 2026-11-26 | T-03 | 已测试 | 大模型网关：DeepSeek 适配器、超时、重试（429 按 Retry-After，封顶一天）、进程内 LRU 缓存、token 计量；上游 model、usage 严格校验（不合法不进日志、计量、缓存）；日志只记本方掌握的值、httpx/httpcore 压到 WARNING、repr 隐藏原文；采样参数构造时校验并归一；经 Codex 四轮审查（20067cc 可以合并），pytest 180 条通过；3 条后续改进转入 T-06 用例（真实 Uvicorn 日志配置下的隐私断言、logger 级别的进程级影响、stop 字节上限）；真实调用冒烟待本人带密钥运行 |
| 2026-11-26 | T-03 | 已验收 | PR #24 合并；实际 3 小时（估 5），含 Codex 四轮审查 |
| 2026-11-26 | T-04 | 已测试 | Android 骨架：只建 `app` 模块，Hilt + Compose + Material 3，占位页手机浅色/深色 Roborazzi 基准图入库；ktlint、detekt（函数 ≤60、文件 ≤400，边界样例验证）、单元测试、assembleDebug、verifyRoborazziDebug 本地通过；CI 加 android 工作流和 gitleaks；本地需 JDK 21（detekt 1.23.8 不支持 JDK 26） |
| 2026-11-26 | T-04 | 已测试 | Codex 第一轮：可以合并，无阻塞；顺手处理 4 条后续改进：清掉 wrapper 配置末尾误写入的 301 HTML，detekt 扫整个 src（含以后的源集），文件 400 行检查覆盖模块和根目录的 Gradle 脚本，build job 声明只读权限；补"改文案则 verify 失败"证据 |
| 2026-11-27 | T-04 | 已验收 | PR #27 合并；实际 3 小时（估 6），含 Codex 一轮审查 |
| 2026-11-26 | T-03 | 已验收 | 大模型网关：DeepSeek 适配器、超时、重试（429 按 Retry-After，封顶一天）、进程内 LRU 缓存、token 计量、日志只记本方掌握的值；pytest 180 条；经 Codex 四轮审查，PR #24 合并；实际 3 小时（估 5）。**未完成**：真实调用冒烟待本人带密钥运行；3 条后续改进已转入 T-06 用例 |
| 2026-11-27 | T-04 | 已验收 | Android 骨架：只建 `app` 模块，Hilt + Compose + Material 3，Roborazzi 浅色/深色基准图；ktlint、detekt（函数 ≤60、文件 ≤400）；CI 加 android 工作流和 gitleaks；本地需 JDK 21；经 Codex 一轮审查，PR #27 合并；实际 3 小时（估 6） |
| 2026-11-27 | 排期 | 已实现 | 本人决定：T-05 拆成 T-05a（#29，5 h）/ T-05b（#30，4 h），必做合计 116 h；T-07 提前，与 T-05a 并行（替代按规则算出的并行候选 T-06），尽早解锁 T-08 标注 |
| 2026-11-27 | 契约 | 已实现 | T-05a 计划阶段发现：`TermBinding.senseId` 用 RESTRICT 时删除课程随建表顺序失败（SQLite 复现），改为 NO ACTION + 延迟检查（D12）；`lemmaKey` 空白按 `Char.isWhitespace()`（D11）；待本人审阅合并后开工 T-05a |
| 2026-11-27 | T-05a | 已测试 | `core/model`（纯 Kotlin JVM）+ `core/database`（Room 2.8.5 v1，11 张表，schema 导出）；导入事务、外键（级联 / RESTRICT / SET NULL / 延迟检查）、JSON 列、映射往返、schema v1 校验；跨表写入走 `writeTransaction`（提交前 `foreign_key_check`：SQLite 延迟外键 COMMIT 失败后事务不回滚），延迟外键表的 DAO 写入为 internal；全部 REAL 值的约束放在实体 / JSON DTO 的 init（`entity/Invariants.kt`）：可空列有限值（SQLite 把 NaN 存成 NULL），绑定置信度 0..1，译文置信度有限值；经 Codex 三轮审查，单元测试 51 条 + ktlint、detekt、assembleDebug、verifyRoborazziDebug、check-docs 本地通过 |
| 2026-11-27 | T-07 | 已测试 | 评测脚本：退出码改为正确率绝对门槛（≥ 85% 为 0，< 85% 为 1，数据错误为 2），删除 `--threshold`；基线逐条记录 passed_ids/failed_ids，报告列出新增失败、已修复和基线里没有记录的条目（不含标准译法，不影响退出码）；`--write-baseline`；实现拆到 `scripts/evallib/`；新增 eval CI；unittest 16 条通过 |
| 2026-11-27 | T-07 | 已测试 | Codex 两轮审查后：输出文件按本人选定的方案 A 改为一条命令只写一个文件（`--report` 与 `--write-baseline` 互斥），不能覆盖输入（基线可原地更新，路径比较含 Windows 末尾点或空格），先编码后原子写入；不是 UTF-8、数字超长、逐条基线正确率与列表不符（分数精确比较，容差 0.01）或为空返回 2；正确率显示向下截断；ACL 继承作为已知限制写进 README（本人决定不修）；删去被 T-07 取代的 A-04 旧行；unittest 23 条通过；Codex 第三轮（a537df0）：可以合并，无阻塞；5 条后续改进转入 T-09 用例（stdout 读端提前关闭时的退出码与"已写入"提示、符号链接加 .. 与硬链接的路径比较、清理失败时保留原错误、1 万条 CLI 边界、真实适配器不把 accepted 放进请求和日志） |
