# 共享数据模型（契约 v1）

> 位置：`android/core/model/`（纯 Kotlin，不依赖 Android）。后端的 Pydantic 模型与此保持字段一致（命名改为 snake_case）。
> **本文件是契约。** 修改流程：先改本文件 → 在 `docs/adr/` 记一条 → 人审阅合并这个文档 PR → 再改代码。
> Beta 0.1 只需要下面标 ✅ 的实体；其余先占位，不建表。

## 1. 标识与哈希约定

- 所有 `id` 都是 `String`。除 `Segment.id`（见下）外，ID 一律由客户端生成随机 UUID（小写、带连字符）；**身份由下面的业务唯一键决定**，数据库里建对应的唯一索引（ADR-0003 D1）：

  | 实体 | 业务唯一键 | 撞键时 |
  |---|---|---|
  | `Document` | `(courseId, contentHash, parserVersion)` | 重新导入同一文件到同一门课：直接打开已有文档，不再解析；已抽取的段落不再抽取，`termsExtractedAt == null` 的段落继续抽取（第 6 节） |
  | `Term` | `(courseId, lemmaKey)`，`lemmaKey` = `lemma` 转小写（`Locale.ROOT`）、合并连续空白、去首尾空白；“空白”按 Kotlin `Char.isWhitespace()` 判断（含不换行空格 U+00A0），连续空白合并为一个 U+0020（ADR-0003 D11） | 复用已有 `Term`，把新的 `surfaceForms` 并入（去重） |
  | `Sense` | `(termId, subjectTag, translation)` | 复用已有 `Sense`，不新建 |

- **抽取结果不覆盖本课已有的选择**：某批 `/v1/terms/extract` 返回的术语如果在本课已经存在，新绑定一律用本课当前的 `Term.chosenSenseId`，忽略响应里的 `chosen_sense_index`；只有新建的 `Term` 才按 `chosen_sense_index` 定初始义项。这样纠错改成的 `PERSONAL` 义项不会被后续批次或重新导入冲掉。
- **新绑定的 `confidence`**（响应里的 `confidence` 是模型对**它自己选的义项**的置信度，不能直接挪给别的义项）：设本课当前义项为 `A`，响应选的义项按 `Sense` 唯一键匹配为 `B`，**按顺序取第一条成立的**：
  1. `A` 是用户纠错选定的（存在未撤销的 `Correction` 且其 `toSenseId == A`）：`1.0`（用户已确认；不论 `B` 是什么，和第 5 节第 3 步纠错时写入的值一致）；
  2. `B == A`：用响应的 `confidence`；
  3. 否则（模型和本课的选择不一致）：`0.0`，必定产出 `LOW_CONFIDENCE_TERM`。
  新建的 `Term` 没有纠错，按 `chosen_sense_index` 定义项，属于情况 2。
- `Document.contentHash` = 文件字节的 SHA-256（十六进制小写）。
- `Segment.id` = `sha256("$parserVersion/$courseId/$contentHash/$structurePath/$normalizedText").take(16)`。
  - `parserVersion` 即 `Document.parserVersion`（`Int`，从 1 开始），哈希输入里写成十进制数字，不带前缀或补零：版本 1 的输入以 `"1/"` 开头。PDF 解析库或段落切分规则有任何变化都要加 1。
  - `courseId` 即该文档所属的 `Document.courseId`。同一份 PDF 导入两门课，段落 ID 不同，两门课的段落、绑定、译文缓存、纠错互不相干（译文本来就依赖课程语境）。
  - `structurePath` 形如 `ch3/sec2/p5`（章节 / 小节 / 段落序号）。
  - `normalizedText` = 合并连续空白、去首尾空白后的原文。
  - 同一份文档、同一门课、同一个 `parserVersion` 重新导入时，段落 ID 保持不变，批注和译文缓存都能复用。
  - `parserVersion` 变了，段落 ID 随之改变：旧的术语绑定、译文缓存和出处一律不沿用，界面提示"解析规则已更新，需要重新导入"，不静默挂到新段落上（见 `docs/plan/risks.md` R1）。
- **偏移**：`TermBinding` 的 `start` / `end`、`SuspectFlag` 的 `sourceStart` / `sourceEnd`（段落原文）和 `targetStart` / `targetEnd`（译文）一律是 **UTF-16 码元偏移，左闭右开**，和 Kotlin `String` 下标一致。补充平面字符（如数学斜体 𝑥，U+1D465）占 2 个码元。后端接口里的偏移也是同一单位（`backend-api.md` 第 0 节，ADR-0003 D5）。
- **时间**：所有表示时刻的 `Long` 字段（`createdAt`、`importedAt`、`lastReviewAt`、`at` 等）都是 **Unix epoch 毫秒（UTC）**。需要"本地日期"的地方在事件发生时按设备当时的时区算好、以 `"YYYY-MM-DD"` 字符串存下，事后不重算（ADR-0003 D7）。
- **同一时刻的先后**：需要"最近一次"的地方不靠时间戳比较，用本地单调递增的 `seq`（见 `Correction`）。

## 2. 实体

```kotlin
// ✅ 课程空间
data class CourseSpace(
    val id: String,
    val name: String,
    val subject: Subject,                 // Beta 0.1：CS 或 OTHER
    val textbook: String?,
    val syllabusKeywords: List<String>,   // 从教学大纲文本中提取
    val glossaryVersion: Long,            // 本课程任一术语译名变动时 +1
    val createdAt: Long,
)
enum class Subject { CS, OTHER }

// ✅ 文档
data class Document(
    val id: String,
    val courseId: String,
    val title: String,
    val source: DocSource,                // Beta 0.1：PDF_TEXT
    val contentHash: String,
    val parserVersion: Int,
    val pageCount: Int,
    val importedAt: Long,
)
enum class DocSource { PDF_TEXT }

// ✅ 段落
data class Segment(
    val id: String,
    val docId: String,
    val order: Int,                       // 阅读顺序
    val structurePath: String,
    val role: SegmentRole,
    val text: String,
    val page: Int,
    val bbox: BBox?,                      // 页面坐标，可为空
    val termsExtractedAt: Long?,          // 该段术语抽取结果入库的时刻；null = 尚未抽取（第 6 节）
)
enum class SegmentRole { BODY, HEADING, DEFINITION, THEOREM, CAPTION, CODE, FORMULA, FOOTNOTE, LIST_ITEM }
data class BBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

// ✅ 术语与义项
data class Term(
    val id: String,
    val courseId: String,
    val lemma: String,                    // 规范形式，如 "binary heap"
    val surfaceForms: List<String>,       // 如 "binary heaps", "Binary Heap"
    val senses: List<Sense>,
    val chosenSenseId: String,            // 本课程当前采用的义项
)
data class Sense(
    val id: String,
    val subjectTag: String,               // 如 "ds"、"os"、"ml"
    val translation: String,              // 规范译名，如 "二叉堆"
    val gloss: String,                    // 一句话释义
    val authority: Authority,
)
enum class Authority { PERSONAL, COURSE, STANDARD, MODEL }   // 优先级从高到低

// ✅ 术语在段落中的位置
data class TermBinding(
    val segmentId: String,
    val termId: String,
    val senseId: String,
    val start: Int,
    val end: Int,
    val confidence: Float,                // 0..1，写入规则见第 1 节"新绑定的 confidence"和第 5 节
)
// 绑定的身份 = (segmentId, start, end)，全局唯一：segmentId 已经包含课程（第 1 节），
// 同一段落内也不会有两个起止位置相同的绑定。数据库里以这三列作唯一键。

// ✅ 译文
data class Translation(
    val segmentId: String,
    val bindingFingerprint: String,       // 见第 3 节
    val text: String,
    val termUsage: List<TermUsage>,
    val flags: List<SuspectFlag>,
    val confidence: Float,                // 0..1，与 TermBinding.confidence 同一取值范围（ADR-0003 D13）
    val modelId: String,
    val promptVersion: String,
    val isOffline: Boolean,               // 离线降级产出
    val createdAt: Long,
    // 不存"是否过期"：译文能不能用，只看 bindingFingerprint 是否等于段落当前指纹（第 3 节）
)
data class TermUsage(
    val termId: String,
    val source: String,                   // 原文中的写法
    val usedTranslation: String,          // 译文中实际用的写法
    val matched: Boolean,                 // 是否与约束一致（由校验器判定）
)
data class SuspectFlag(
    val kind: SuspectKind,
    val sourceStart: Int, val sourceEnd: Int,
    val targetStart: Int?, val targetEnd: Int?,
    val detail: String,                   // 给用户看的一句话说明
    val alternatives: List<String>,
)
enum class SuspectKind { LOW_CONFIDENCE_TERM, TERM_MISMATCH, NUMBER, UNIT, NEGATION, MODAL, COMPARISON, FORMULA_ALTERED }

// ✅ 纠错记录
data class Correction(
    val id: String,
    val courseId: String,
    val termId: String,
    val fromSenseId: String,
    val toSenseId: String,                // 新建的 PERSONAL 义项或已有义项
    val changes: List<BindingChange>,     // 本次实际改动的每一个绑定，撤销时按它原样还原
    val createdAt: Long,
    val seq: Long,                        // 本机单调递增，决定"最近一次"；不用 createdAt 比较先后
    val undone: Boolean,
)
data class BindingChange(
    val segmentId: String,
    val start: Int, val end: Int,         // 与 segmentId 一起确定是哪一个绑定
    val beforeSenseId: String,
    val afterSenseId: String,
    val beforeConfidence: Float,          // 撤销时连同义项一起还原
    val afterConfidence: Float,
)

// ✅ 掌握度（Beta 0.1 只用 state，其余字段为 Beta 0.5 的 FSRS 预留）
data class Mastery(
    val termId: String,
    val state: TermState,
    val stability: Float?,
    val difficulty: Float?,
    val lastReviewAt: Long?,
)
enum class TermState { UNSEEN, SEEN, KNOWN, FAMILIAR, USABLE }

// ✅ 出处（Beta 0.1 只有 READING）
data class Provenance(
    val id: String,
    val termId: String,
    val kind: ProvenanceKind,
    val docId: String?, val segmentId: String?, val page: Int?,
    val at: Long,
)
enum class ProvenanceKind { READING, LECTURE, ANNOTATION, EXPRESSION }

// ✅ 阅读日（只在端侧，不上传；供第 4 节的 sessionsReadInCourse 使用）
data class ReadingDay(
    val courseId: String,
    val localDate: String,                // "YYYY-MM-DD"，按阅读发生时的设备时区计算
    val dwellMs: Long,                    // 当天在本课程阅读页的累计停留
)
// 身份 = (courseId, localDate)。阅读页在前台时累加 dwellMs；跨过本地零点时，零点之后的时长记到新的一天。

// ⏳ Beta 0.5 起：Annotation、LectureSession、Utterance
```

## 3. 译文缓存与失效

- 常量 `LOW_CONFIDENCE_THRESHOLD = 0.6`。客户端和服务端（`backend-api.md` 第 3 节）用同一个值；要改必须同时改两份契约。
- `bindingFingerprint` = 段落内所有术语绑定按 `start` 排序后，拼接 `"$start-$end:$termId=$senseId:$band"` 再取 SHA-256 前 16 位。起止位置也在内：重新抽取术语后绑定的位置变了，指纹就变，不会复用标在旧位置上的疑点。`band` 是 `L`（`confidence < LOW_CONFIDENCE_THRESHOLD`）或 `H`。这样绑定的置信度跨过阈值时指纹会变，不会复用带着旧疑点的译文；阈值同侧的小幅变化不触发重译。
- 译文缓存键 = `(segmentId, bindingFingerprint)`。某个术语改了义项，只有含该术语的段落指纹会变，其他段落的缓存不受影响。
- **译文是否可用，只有这一条规则**：存在 `bindingFingerprint` 等于段落当前指纹的 `Translation`，就用它；否则该段"需要翻译"——视口内立即请求，视口外滚动到时再请求。等待期间显示原文；如果该段有别的指纹下的较早译文，可以显示它并标注"正在更新"。纠错、撤销、重新抽取术语都走这一条，没有例外。
- **还没抽取术语的段落（`Segment.termsExtractedAt == null`）不发翻译请求**：它的绑定集合为空只是"还没准备好"，不是"确实没有术语"，用空指纹翻译会缓存一份没有术语约束的译文。这类段落显示原文，标注"正在分析术语"；抽取入库后再按上一条处理。抽取完成、确实没有术语的段落，按空绑定集合计算指纹，正常翻译。
- 旧指纹下的译文不删除（撤销时可能再次用到）；Beta 0.1 不做清理。

## 4. 渐隐策略接口（`core/domain/fade/`）

```kotlin
data class FadeInput(
    val role: SegmentRole,
    val unmasteredTermCount: Int,         // state < FAMILIAR 的术语数
    val syntaxComplexity: Float,          // 0..1，Beta 0.1 用句长 + 从句标记的启发式
    val density: Density,
    val sessionsReadInCourse: Int,        // 冷启动：前 3 次偏保守
)
sealed interface Density {
    data object Auto : Density
    data class Manual(val level: FadeLevel) : Density
    data object Tired : Density           // "今天累了"：一律 L0
}
enum class FadeLevel { L0_FULL, L1_TERMS_KEPT, L2_GLOSSED, L3_ORIGINAL }

fun decideFadeLevel(input: FadeInput): FadeLevel
```

规则以计划书 2.3 K4 为准；定义、定理段落在 `Auto` 下最多到 `L1_TERMS_KEPT`。

**Beta 0.1 的冷启动（没有做摸底时）**：K4 假设先做摸底，而 Beta 0.1 的摸底（F2）是应做档，所以必须能在没有任何 `Mastery` 记录时工作：

- 没有 `Mastery` 记录的术语按 `UNSEEN` 处理，计入 `unmasteredTermCount`。
- `sessionsReadInCourse` = 本课程 `ReadingDay` 中 `dwellMs ≥ 60_000` 的记录条数（端侧计算，不上传；日期口径见第 1 节"时间"）。
- `Auto` 下 `sessionsReadInCourse < 3` 时偏保守：结果最多到 `L1_TERMS_KEPT`。
- `Manual(level)` 一律采用用户选的层级，**包括定义、定理段落**（"定义、定理最多到 L1"只约束 `Auto`）；`Tired` 一律 `L0_FULL`。
- 做了摸底（F2）后，"认识"的术语写成 `KNOWN` 作为先验，其余规则不变。

T-17 的表驱动测试和 T-22 的旅程 A 验收共用以上定义。

## 5. 纠错传播（客户端）

原则：**记快照，按快照还原**。撤销不靠"把 `to` 改回 `from`"推算，而是把本次实际改过的每一个绑定原样改回去；译文是否可用一律按第 3 节判断，撤销没有特殊的缓存规则。

记号：本次纠错把术语 `t` 从义项 `from` 改为 `to`。

1. 新建 `Authority.PERSONAL` 的 `Sense`（或选用已有义项）作为 `to`，`Term.chosenSenseId = to`，`CourseSpace.glossaryVersion += 1`。
2. 找出**本课程内、`termId = t` 且 `senseId = from`** 的全部 `TermBinding`。同一 `termId` 绑定到其他义项的绑定（包括同一段落里的另一处）、其他课程的绑定都不动（见 `docs/plan/risks.md` R2）。
3. 对第 2 步的每个绑定，记一条 `BindingChange(segmentId, start, end, before = from, after = to, beforeConfidence = 当前值, afterConfidence = 1.0)`，再把它的 `senseId` 改为 `to`、`confidence` 改为 `1.0`（用户已确认，第 1 节情况 1）。写入 `Correction(fromSenseId = from, toSenseId = to, changes = 这些记录)`。第 1–3 步在同一个数据库事务里完成。
4. 受影响段落的指纹随之改变，按第 3 节的规则显示和请求译文。
5. 撤销：只能撤销该术语**最近一次**（`seq` 最大）未撤销的 `Correction`（更早的按 `seq` 倒序逐个撤销）。在同一个事务里：对 `changes` 里的每一条，找到 `(segmentId, start, end)` 对应的绑定，确认它当前的 `senseId == after`，再把 `senseId` 改为 `before`、`confidence` 改为 `beforeConfidence`（任何一条不满足就整个撤销失败并报错，不做部分还原）；`Term.chosenSenseId = fromSenseId`；`glossaryVersion += 1`；`Correction.undone = true`。之后按第 3 节显示：旧指纹下有译文就直接用，没有（比如当时一直在视口外、从未翻译过）就按"需要翻译"处理。
6. 连续纠错：第二次纠错（`to → x`）的第 2 步按 `senseId = to` 查找，能找到第一次改过的绑定；它自己的 `changes` 只记录第二次实际改动的绑定。
7. 性能（应做档，T-28）：第 2–3 步在 1000 段文档上 ≤ 1 s。必做档只要求正确性。
8. **迟到绑定并入快照**（抽取未完成时纠错）：纠错的 `from` 总是纠错那一刻的 `chosenSenseId`，所以术语 `t` 未撤销的 `Correction` 按 `seq` 排列是一条链 `C1(s0→s1)、C2(s1→s2)…Ck(→sk)`，`sk` 就是当前 `chosenSenseId`。某批抽取给已有术语 `t` 写入新绑定时，在**同一个事务**里：
   - 绑定按 `sk` 写入，`confidence` 按第 1 节规则——`sk` 是未撤销纠错的 `toSenseId`，所以总是情况 1，即 `1.0`，与模型是否也选了 `sk` 无关；
   - 对链上每个 `Ci`，向它的 `changes` 追加一条 `BindingChange(before = Ci.from, after = Ci.to)`；`afterConfidence = 1.0`；`beforeConfidence` 对 `C1` 取 **`C1` 生效前的基线**：那时 `t` 没有任何未撤销的纠错，所以不看情况 1，只按情况 2、3 以 `s0` 为本课义项计算（模型选 `s0` 用响应分数，否则 `0.0`）——即使链上后面的纠错又改回了 `s0`（如 `C2(s1→s0)`）也一样；对其余 `Ci` 为 `1.0`（`Ci.from` 是 `C(i-1)` 选定的义项）。每条追加记录的 `after` / `afterConfidence` 都等于该绑定在撤销到这一步之前的实际值。
   这样逐次撤销到 `C1` 时，迟到的绑定和纠错前就入库的绑定一样回到 `s0`，满足 F9"撤销后完全恢复"。已撤销的 `Correction` 不追加。

T-20 的用例至少覆盖：
- 同一 `termId` 绑定到其他义项的段落不受影响；其他课程不受影响。
- 一次撤销包含多条 `changes`，其中一条的当前义项与 `after` 不符：撤销失败，所有绑定、`chosenSenseId`、`glossaryVersion` 和 `Correction.undone` 都保持原值。
- 同一份 PDF 导入两门课，在一门课里纠错和撤销，另一门课的绑定和译文不变。
- 同一段落里 `t` 出现两处、分别绑定 `s1`、`s3`：做 `s1 → s3`、`s3 → s4`，再逐次撤销，每一步的绑定组合和指纹都与对应时刻一致，最终回到 `(s1, s3)`。
- 段落一直在视口外，连续纠错后撤销：旧指纹下没有译文时，该段按"需要翻译"处理，滚动到时请求，不报错、不显示错配的译文。
- 迟到绑定（第 8 步）：做 `s0 → s1`、`s1 → s2` 后某批抽取写入 `t` 的新绑定（模型选 `s0`、`0.9`），绑定为 `(s2, 1.0)`；撤销一次回到 `(s1, 1.0)`，再撤销回到 `(s0, 0.9)`，与纠错前入库的绑定状态一致；若模型选的是别的义项，最终为 `(s0, 0.0)`。
- 先纠错 `s0 → s1`，迟到绑定的模型也选 `s1`、置信度 `0.4`：写入 `(s1, 1.0)`，无疑点；撤销后为 `(s0, 0.0)`（模型选的 `s1` 与 `s0` 不一致）。
- 链上义项回到起点：做 `C1(s0→s1)`、`C2(s1→s0)` 后，迟到绑定的模型选 `s0`、置信度 `0.4`：写入 `(s0, 1.0)`；撤销 `C2` 后为 `(s1, 1.0)`，再撤销 `C1` 后为 `(s0, 0.4)`，有 `LOW_CONFIDENCE_TERM`。
- 撤销后再重放同一批抽取结果（第 6 节第 2 步）：已抽取的段落被跳过，绑定不变。

## 6. 落库约定（Room，`core/database`）

ADR-0003 D2、D4。表名、索引、DAO 命名和 converter 实现由 T-05 定。

**实体与表**
- `core/model` 的 data class 是领域模型，不带任何 Room 注解；Room 实体单独定义在 `core/database`，由映射函数互转。
- 各占一张表：`CourseSpace`、`Document`、`Segment`、`Term`、`Sense`、`TermBinding`、`Translation`、`Correction`、`Mastery`、`Provenance`、`ReadingDay`。`Sense` 拆表是因为 `TermBinding`、`Correction` 要按 `senseId` 引用它；`Term.senses` 由 DAO 组装。
- 只随父项整体读写、不按内容查询的列表存成 JSON 文本列：`CourseSpace.syllabusKeywords`、`Term.surfaceForms`、`Translation.termUsage`、`Translation.flags`、`Correction.changes`。
- 主键：有 `id` 的实体用 `id`；`TermBinding` 用 `(segmentId, start, end)`；`Translation` 用 `(segmentId, bindingFingerprint)`；`Mastery` 用 `termId`；`ReadingDay` 用 `(courseId, localDate)`。业务唯一键见第 1 节。

**外键与删除**（Beta 0.1 没有删除课程、文档的功能，这里先定方向，免得以后改表）
- 级联删除：`CourseSpace` → `Document`、`Term`、`Correction`、`ReadingDay`；`Document` → `Segment`；`Segment` → `TermBinding`、`Translation`；`Term` → `Sense`、`Mastery`、`Provenance`。
- `Sense` 不单独删除：Beta 0.1 只在删除所属 `Term`（随课程级联）时删除 `Sense`。原因是 `Correction` 的 `fromSenseId` / `toSenseId` 和 `changes` 里的 `beforeSenseId` / `afterSenseId` 也引用义项，而 `changes` 是 JSON 列，外键管不到。被引用的 `Sense` 禁止删除，两条外键的写法不同（ADR-0003 D12）：`Term.chosenSenseId → Sense` 用 RESTRICT（删除时当下拒绝）；`TermBinding.senseId → Sense` 用 NO ACTION 并延迟检查（事务提交时拒绝）。不对 `TermBinding.senseId` 用 RESTRICT：SQLite 的 RESTRICT 在改动当下检查、不受延迟声明影响，而删除课程时 `Term → Sense` 与 `Document → Segment → TermBinding` 两条级联的先后由建表顺序决定，用 RESTRICT 时删除课程会随顺序失败。
- `Term.chosenSenseId → Sense` 与 `Sense.termId → Term` 互相引用：外键声明为延迟检查（`deferred = true`，事务提交时才检查；对 RESTRICT 而言只推迟插入和更新时的检查，删除仍当下拒绝），新建术语时先写 `Term`、`Sense` 再提交。具体由 T-05 实现并测试。
- `Provenance.docId` / `segmentId` 删除时置空（SET NULL）。

**事务入口**
- 跨表写入只通过 `core/database` 里的事务写入类完成，内部用 `withTransaction`；UI 和 domain 不自己拼事务。至少包括：导入原文、提交一批抽取结果、纠错、撤销（第 5 节第 1–3 步、第 5 步）。

**导入的提交单元**
1. 解析完成后，在**一个事务**里写入 `Document` 和它的全部 `Segment`（`termsExtractedAt = null`）。这之后就能阅读原文，断网也一样。
2. 按阅读顺序每批最多 40 段调用 `/v1/terms/extract`；每批结果在**一个事务**里写入，**只处理事务内重新读到 `termsExtractedAt == null` 的段落**，其余段落的结果整段丢弃：按第 1 节的唯一键合并 `Term`、`Sense`，写入这些段落的 `TermBinding`（义项、置信度按第 1 节，已有纠错的术语按第 5 节第 8 步并入快照），再把这些段落的 `termsExtractedAt` 设为当前时刻。
3. 某批失败：该批段落保持 `termsExtractedAt = null`，已提交的批次不回滚。重试只发 `termsExtractedAt == null` 的段落。同一批结果重复提交（包括中间做过纠错和撤销）时，第 2 次起所有段落都已抽取，整批跳过，不改动任何绑定——幂等靠"已抽取就跳过"保证，不靠重写。
4. 续跑：进程被杀、断网或用户离开后，下次打开该文档（包括重新导入同一文件，第 1 节）时，对 `termsExtractedAt == null` 的段落从第 2 步继续，不重新解析。
5. 第 3 节：`termsExtractedAt == null` 的段落不请求翻译。

T-05 的 DAO 测试至少覆盖：重新导入同一文件不新建 `Document`、不撞段落主键，并继续抽取未完成的段落；同一批结果提交两次，第二次不改动任何绑定；按第 1 节三种情况（按顺序取第一条成立的）写 `confidence`，含"本课义项是纠错选定的、模型也选了它但置信度低于阈值"时仍为 `1.0`；两批结果含同一 `lemmaKey` 只得到一个 `Term`；已有 `Term` 的新绑定用本课的 `chosenSenseId`；某批事务中途失败，该批段落的绑定和 `termsExtractedAt` 都不变。
