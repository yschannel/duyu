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

具体条文见 `docs/api/data-model.md` 第 1、2、3、5、6 节和 `docs/api/backend-api.md` 第 0、2、3 节。

## 后果

- 好处：导入、绑定、纠错、译文缓存依赖同一套身份，重导和分批抽取不会撞键，也不会冲掉纠错；跨端偏移的单位只有一个；服务端缓存不会再漏掉影响产物的输入。
- 代价：
  - 一门课里同一术语只有一个当前义项，同一课程内的一词多义不支持（Beta 0.1 接受）；
  - 翻译每段调用一次模型，请求数比整批调用多；
  - 抽取接口的缓存按整批计算，批的组成一变就不命中；
  - 以后若要拆 feature 模块，要从 `app` 里搬包。
- 以后注意：
  - 改 `lemmaKey` 的规范化规则等于改 `Term` 的身份，需要迁移和新的 ADR；
  - 往翻译提示词里加任何输入，都会改变缓存键，这符合预期，但要同时升提示词版本号；
  - 如果要把 `confidence` 放进提示词，先回到本 ADR 的 D8 重新决定。
