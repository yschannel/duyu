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
| 2026-11-26 | T-03 | 已验收 | 大模型网关：DeepSeek 适配器、超时、重试（429 按 Retry-After，封顶一天）、进程内 LRU 缓存、token 计量、日志只记本方掌握的值；pytest 180 条；经 Codex 四轮审查，PR #24 合并；实际 3 小时（估 5）。**未完成**：真实调用冒烟待本人带密钥运行；3 条后续改进已转入 T-06 用例 |
| 2026-11-27 | T-04 | 已验收 | Android 骨架：只建 `app` 模块，Hilt + Compose + Material 3，Roborazzi 浅色/深色基准图；ktlint、detekt（函数 ≤60、文件 ≤400）；CI 加 android 工作流和 gitleaks；本地需 JDK 21；经 Codex 一轮审查，PR #27 合并；实际 3 小时（估 6） |
| 2026-11-27 | 排期 | 已实现 | 本人决定：T-05 拆成 T-05a（#29，5 h）/ T-05b（#30，4 h），必做合计 116 h；T-07 提前，与 T-05a 并行（替代按规则算出的并行候选 T-06），尽早解锁 T-08 标注 |
| 2026-11-27 | 契约 | 已实现 | T-05a 计划阶段发现：`TermBinding.senseId` 用 RESTRICT 时删除课程随建表顺序失败（SQLite 复现），改为 NO ACTION + 延迟检查（D12）；`lemmaKey` 空白按 `Char.isWhitespace()`（D11）；待本人审阅合并后开工 T-05a |
| 2026-11-27 | T-07 | 已测试 | 评测脚本：退出码改为正确率绝对门槛（≥ 85% 为 0，< 85% 为 1，数据错误为 2），删除 `--threshold`；基线逐条记录 passed_ids/failed_ids，报告列出新增失败、已修复和基线里没有记录的条目（不含标准译法，不影响退出码）；`--write-baseline`；实现拆到 `scripts/evallib/`；新增 eval CI；unittest 16 条通过 |
| 2026-11-27 | T-07 | 已测试 | Codex 两轮审查后：输出文件按本人选定的方案 A 改为一条命令只写一个文件（`--report` 与 `--write-baseline` 互斥），不能覆盖输入（基线可原地更新，路径比较含 Windows 末尾点或空格），先编码后原子写入；不是 UTF-8、数字超长、逐条基线正确率与列表不符（分数精确比较，容差 0.01）或为空返回 2；正确率显示向下截断；ACL 继承作为已知限制写进 README（本人决定不修）；删去被 T-07 取代的 A-04 旧行；unittest 23 条通过；Codex 第三轮（a537df0）：可以合并，无阻塞；5 条后续改进转入 T-09 用例（stdout 读端提前关闭时的退出码与"已写入"提示、符号链接加 .. 与硬链接的路径比较、清理失败时保留原错误、1 万条 CLI 边界、真实适配器不把 accepted 放进请求和日志） |
| 2026-11-28 | 规则 | 已实现 | 本人决定：每个 PR 在 status.md 只记一行，各轮审查原地更新这一行、过程写在 PR 评论；实际工时合并前写进这一行，不另开 PR（AGENTS 第 4、8 节，NEXT-STEP，PR 模板）；待本人审阅合并 |
| 2026-11-27 | T-05a | 已测试 | `core/model`（纯 Kotlin JVM）+ `core/database`（Room 2.8.5 v1，11 张表，schema 导出）；导入事务、外键（级联 / RESTRICT / SET NULL / 延迟检查）、JSON 列、映射往返、schema v1 校验；跨表写入走 `writeTransaction`（提交前 `foreign_key_check`：SQLite 延迟外键 COMMIT 失败后事务不回滚），延迟外键表的 DAO 写入为 internal；全部 REAL 值的约束放在实体 / JSON DTO 的 init（`entity/Invariants.kt`）：可空列有限值（SQLite 把 NaN 存成 NULL），置信度（绑定、纠错快照、译文，D13）0..1；整数约束（区间 0 ≤ start < end、parserVersion ≥ 1、计数和时长不为负、疑点译文偏移全有或全无）与 `correction.seq` 唯一索引；五个 JSON 列都在实体构造时解码校验，疑点区间 0 ≤ start ≤ end；要对照原文或跨行的约束转 T-05b / T-20；经 Codex 四轮审查加一次窄复核，单元测试 59 条 + ktlint、detekt、assembleDebug、verifyRoborazziDebug、check-docs 本地通过 |
| 2026-11-28 | 契约 | 已实现 | 本人决定：`Translation.confidence` 取值 0..1（ADR-0003 D13）；待本人审阅合并，合并后 `TranslationEntity` 改用 0..1 检查 |
| 2026-11-28 | T-05b | 已测试 | 抽取批次事务写入 `ExtractionWriter`（经 `writeTransaction`）：事务内重读段落，只处理未抽取的，其余整段丢弃，只落在已抽取段落上的术语整条忽略；`Term` 按 `lemmaKey` 合并、`surfaceForms` 去重，`Sense` 按唯一键复用；已有术语用本课 `chosenSenseId`；`confidence` 按第 1 节三种情况（纯函数 `ExtractionRules.kt`）；迟到绑定给未撤销纠错链上每条 `Correction` 追加快照，链损坏整批拒绝；偏移按 UTF-16 对照原文、surface 必须与原文一致，否则整批拒绝；输入类型 `core/model/Extraction.kt` 按 backend-api.md 第 2 节，抽取义项的 authority 只收 STANDARD / MODEL（Codex 第 1 轮阻塞项，已有的 PERSONAL 义项照常复用）；`SegmentDao`、`CorrectionDao` 改为抽象类以放 internal 写入方法；不改表；单元测试 76 条（database 72）+ ktlint、detekt、assembleDebug、verifyRoborazziDebug 本地通过；Codex 第 1 轮 2 条后续改进：转入 T-20 用例（用正式纠错 / 撤销入口覆盖"活动链 + 同批同 lemmaKey 多条结果 + 同段多处"，逐位置核对还原；断链时整批回滚、同实例可继续写入的库用例），转入 T-15 用例（用真实抽取响应核对含不换行空格、组合字符的 surface 与 UTF-16 原文切片逐字一致；Codex 建议放 T-12，但 T-12 只对 mock 联调，真实响应在 T-15 才接入）；经 Codex 两轮审查（2a3855e）：可以合并，无阻塞；实际 4 小时（估 4） |
| 2026-11-28 | T-08 | 已测试 | 术语基准第一版：*Open Data Structures (in Java)*（CC BY）为来源，DeepSeek 经网关抽 145 条候选（只要术语和原句），按术语组用种子 20261128 分成 benchmark 50 / dev 20 / 备用 10；本人决定改为 Claude 与 GPT 两个非 DeepSeek 模型独立双标注，`accepted` 只收两边一致的译法，25 条（15 条低把握 + 10 条抽查）经术语在线查证后由本人仲裁，弃 7 条、备用补 6 条；标注规则与局限写进 `eval/README.md`；Codex 第 1 轮：7 条 context 的 PDF 抽取问题（上下标改用 TeX 记法、`B-tree` 连字符、两条残句补全或弃用：ds-0019 弃、备用补 ds-0069），README 对账改为按唯一 id（3 条整词对上审定名，4 条只对上相近词条或组成词）并补两条计分局限；本人确认保留"漏收同义译法查证后单独 PR 补标"，转入 T-09 用例：保留冻结版原始成绩，补标后用同一批预测另算新版成绩，两者都对照 85% 门槛；格式检查、eval unittest、check-docs 本地通过；经 Codex 两轮审查（6ad7b9a）：可以合并，无阻塞；待本人验收后手动关闭 #40 |
