# ADR-0003：身份、落库、跨端边界与模块划分

- **日期**：2026-11-25
- **状态**：提议（本 PR 合入即为已采纳）

## 背景

T-01 交接的待办第 2 条：请 Codex 做"返工风险排查"，找出现在不定、以后改代价大的决定（排查对象 main `2f57d88`）。Codex 列了 8 条，Claude Code 对照 `docs/api/` 和 `docs/plan/` 逐条核实，并补了 4 处契约缺口：

- 同一文件重新导入同一门课时，`Document` 身份未定，段落主键会冲突；
- 后续抽取批次可能冲掉纠错后的 `chosenSenseId`；
- 未抽取术语的段落按空指纹翻译，会缓存没有术语约束的译文；
- 冷启动规则要用的"阅读日"没有任何实体记录。

本人逐条拍板，全部采用下面的选项。这些决定必须在 T-03、T-04、T-05、T-06 开工前合入。

## 决定

- **D1 身份**：除 `Segment.id`（内容哈希，不变）外，ID 都是客户端随机 UUID；身份由业务唯一键决定：`Document (courseId, contentHash, parserVersion)`、`Term (courseId, lemmaKey)`、`Sense (termId, subjectTag, translation)`。重新导入同一文件到同一门课时直接打开已有文档。已有术语的新绑定一律沿用本课的 `chosenSenseId`。没选确定性 ID：Beta 0.1 不跨设备同步，用不上它的好处，反而要把参与哈希的字段固定成长期约定。
- **D2 落库**：`core/model` 不带 Room 注解，Room 实体放在 `core/database`，两者用映射转换。`Sense` 单独成表；只随父项读写的列表存 JSON。外键以级联删除为主，被引用的 `Sense` 禁止删除。没选全部规范化：唯一需要按列表内容查询的是纠错查绑定，而绑定本来就是单独的表。
- **D3 契约来源**：Schema 从 Pydantic 导出并提交进仓库，CI 检查导出结果与提交的版本一致；另有手写黄金样例固定预期，两端都消费这组样例。Android 不引入 Schema 校验库。没选手写独立 Schema：那样 md、Schema、Pydantic 就是三份定义要同步。
- **D4 导入提交单元**：先在一个事务里提交原文，抽取结果按批提交，每段用 `termsExtractedAt` 标记是否已抽取，失败后只重试没抽取的段落；没抽取的段落不发翻译请求。跨表写入只走 `core/database` 的事务写入类。没选"一次提交"：那样断网时整次导入会失败，与 F10 冲突。
- **D5 偏移**：所有偏移（端侧和接口）都是 UTF-16 码元、左闭右开。Python 内部用码点，只在 HTTP 边界由 `app/text/offsets.py` 转换。
- **D6 Android 模块**：`core/model`、`core/domain`、`core/database`、`core/network`、`core/designsystem` 做成 Gradle 模块；`course`、`reader`、`term` 三个功能先作为 `app` 里的独立包，不建 feature 模块。每个模块等到有代码的那个 issue 才建。依赖方向见 `android/AGENTS.md`。计划书 2.1.3 里"按模块分工"的前提已被 ADR-0002 取消；真正需要 Gradle 强制的是 `core/model`、`core/domain` 不依赖 Android SDK。
- **D7 时间**：时刻一律用 epoch 毫秒（UTC）；本地日期在事件发生时算好，以字符串存下；新增 `ReadingDay` 实体；`Correction.seq` 决定"最近一次"。没选"存时区事后重算"：一台设备、不同步，用不上。
- **D8 服务端缓存键**：由网关按完整的有效模型输入计算；翻译每段单独调用一次模型；`confidence` 不进提示词。这样修正了原契约里缓存键漏掉 `CourseContext`、`target_lang`、`role` 的问题。

**Codex 第一轮审查后的补充（2026-11-25，本人确认 D9、D10）**
- **D9 迟到绑定并入快照**：抽取未完成时做了纠错，之后才入库的绑定追加进该术语每一条未撤销 `Correction` 的 `changes`，逐次撤销后能回到纠错前的义项（F9"撤销后完全恢复"）。没选"抽取完成前禁用纠错"：一直断网时就永远改不了。
- **D10 新绑定的置信度按来源确定**：按顺序取第一条成立的：本课义项由用户纠错选定时记 `1.0`（第二轮审查后调到最前，否则模型也选中该义项但分数低时会与纠错写入的值冲突）；模型选的义项和本课一致时用模型分数；两者不一致时记 `0.0`，必定标疑点。纠错把绑定的置信度改为 `1.0`，撤销时连同义项一起还原（`BindingChange` 增加 `beforeConfidence` / `afterConfidence`）。
- 抽取提交改为"已抽取就跳过"，重复提交不再重写绑定；打开或重新导入文档时继续抽取未完成的段落；`Sense` 不单独删除，因为纠错历史也引用它。

**T-05a 计划阶段的补充（2026-11-27，本人确认 D11、D12）**
- **D11 `lemmaKey` 的空白**：按 Kotlin `Char.isWhitespace()` 判断（含 U+00A0 等不换行空格），连续空白合并为一个 U+0020。PDF 抽出的文本常带不换行空格；只认 ASCII 空白时，`binary heap` 和带 U+00A0 的 `binary heap` 会成为两个 `Term`。没选正则 `\s`：它在 JVM 上只匹配 ASCII 空白。
- **D12 被绑定引用的 `Sense`**：`TermBinding.senseId → Sense` 由 RESTRICT 改为 NO ACTION + 延迟检查。SQLite 的 RESTRICT 是动作，在改动当下检查，`DEFERRABLE` 对它无效；删除课程会同时经过 `Term → Sense` 和 `Document → Segment → TermBinding` 两条级联，先后取决于建表顺序。用 SQLite 3.40.1 复现：`document` 表先建时删除课程报 `FOREIGN KEY constraint failed`，`term` 表先建时成功；改为延迟检查后两种顺序都成功，单独删除仍被绑定引用的 `Sense` 在提交时失败。`Term.chosenSenseId` 保留 RESTRICT：删除 `Term` 时它自己的行先被删，不受影响。

**T-05a 审查后的补充（2026-11-28，本人确认 D13）**
- **D13 译文置信度的范围**：`Translation.confidence` 取值 0..1，和 `TermBinding.confidence` 一致。原契约只给了示例值，没有写范围；T-05a 的 Codex 第三轮审查发现 ±∞ 能原样存取，当时只能先要求有限值。写明范围之后，`core/database` 的 `TranslationEntity` 改用和绑定相同的 0..1 检查。

**T-06 审查后的补充（2026-11-30，本人确认 D14）**
- **D14 抽取批内段落 ID 唯一**：`POST /v1/terms/extract` 同一批的 `segments[].id` 必须互不相同，重复时整批返回 `BAD_REQUEST`。响应里的 `occurrences` 只用 `segment_id` 指回原文，两段同 ID 时偏移会按另一段的原文换算（T-06 的 Codex 第 1 轮复现："𝑥 key" 与 "xx key" 同 ID，返回的区间切出来是 " ke"）。服务端已在 T-06（PR #44）实现；客户端按阅读顺序分批时本来不会重复，T-12 按这条校验。没选"按位置对应"：响应里的术语跨段合并，没有段落下标可用。`/v1/translate` 逐段输出、不按 ID 查原文，不加这条限制。

具体条文见 `docs/api/data-model.md` 第 1、2、3、5、6 节和 `docs/api/backend-api.md` 第 0、2、3 节。

## 后果

- 好处：导入、绑定、纠错、译文缓存依赖同一套身份，重导和分批抽取不会撞键，也不会冲掉纠错；跨端偏移的单位只有一个；服务端缓存不会再漏掉影响产物的输入。
- 代价：
  - 一门课里同一术语只有一个当前义项，自动抽取不逐处选义：新绑定一律用本课当前义项。已有绑定仍可以指向不同义项（如纠错只改了绑定到 `from` 的那些），第 5 节的语义不变（Beta 0.1 接受）；
  - 翻译每段调用一次模型，请求数比整批调用多；
  - 抽取接口的缓存按整批计算，批的组成一变就不命中；
  - 以后若要拆 feature 模块，要从 `app` 里搬包。
- 以后注意：
  - 改 `lemmaKey` 的规范化规则等于改 `Term` 的身份，需要迁移和新的 ADR；
  - 往翻译提示词里加任何输入，都会改变缓存键，这符合预期，但要同时升提示词版本号；
  - 如果要把 `confidence` 放进提示词，先回到本 ADR 的 D8 重新决定。
