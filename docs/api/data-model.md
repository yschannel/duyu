# 共享数据模型（契约 v1）

> 位置：`android/core/model/`（纯 Kotlin，不依赖 Android）。后端的 Pydantic 模型与此保持字段一致（命名改为 snake_case）。
> **本文件是契约。** 修改流程：先改本文件 → 在 `docs/adr/` 记一条 → 人审阅合并这个文档 PR → 再改代码。
> Beta 0.1 只需要下面标 ✅ 的实体；其余先占位，不建表。

## 1. 标识与哈希约定

- 所有 `id` 都是 `String`。
- `Document.contentHash` = 文件字节的 SHA-256（十六进制小写）。
- `Segment.id` = `sha256("$parserVersion/$courseId/$contentHash/$structurePath/$normalizedText").take(16)`。
  - `parserVersion` 即 `Document.parserVersion`（`Int`，从 1 开始），哈希输入里写成十进制数字，不带前缀或补零：版本 1 的输入以 `"1/"` 开头。PDF 解析库或段落切分规则有任何变化都要加 1。
  - `courseId` 即该文档所属的 `Document.courseId`。同一份 PDF 导入两门课，段落 ID 不同，两门课的段落、绑定、译文缓存、纠错互不相干（译文本来就依赖课程语境）。
  - `structurePath` 形如 `ch3/sec2/p5`（章节 / 小节 / 段落序号）。
  - `normalizedText` = 合并连续空白、去首尾空白后的原文。
  - 同一份文档、同一门课、同一个 `parserVersion` 重新导入时，段落 ID 保持不变，批注和译文缓存都能复用。
  - `parserVersion` 变了，段落 ID 随之改变：旧的术语绑定、译文缓存和出处一律不沿用，界面提示"解析规则已更新，需要重新导入"，不静默挂到新段落上（见 `docs/plan/risks.md` R1）。
- `TermBinding` 的 `start` / `end` 是段落原文中的字符偏移（UTF-16，左闭右开，和 Kotlin `String` 一致）。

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
    val confidence: Float,                // 0..1，来自 /v1/terms/extract 的义项置信度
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
    val confidence: Float,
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
    val undone: Boolean,
)
data class BindingChange(
    val segmentId: String,
    val start: Int, val end: Int,         // 与 segmentId 一起确定是哪一个绑定
    val beforeSenseId: String,
    val afterSenseId: String,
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

// ⏳ Beta 0.5 起：Annotation、LectureSession、Utterance
```

## 3. 译文缓存与失效

- 常量 `LOW_CONFIDENCE_THRESHOLD = 0.6`。客户端和服务端（`backend-api.md` 第 3 节）用同一个值；要改必须同时改两份契约。
- `bindingFingerprint` = 段落内所有术语绑定按 `start` 排序后，拼接 `"$start-$end:$termId=$senseId:$band"` 再取 SHA-256 前 16 位。起止位置也在内：重新抽取术语后绑定的位置变了，指纹就变，不会复用标在旧位置上的疑点。`band` 是 `L`（`confidence < LOW_CONFIDENCE_THRESHOLD`）或 `H`。这样绑定的置信度跨过阈值时指纹会变，不会复用带着旧疑点的译文；阈值同侧的小幅变化不触发重译。
- 译文缓存键 = `(segmentId, bindingFingerprint)`。某个术语改了义项，只有含该术语的段落指纹会变，其他段落的缓存不受影响。
- **译文是否可用，只有这一条规则**：存在 `bindingFingerprint` 等于段落当前指纹的 `Translation`，就用它；否则该段"需要翻译"——视口内立即请求，视口外滚动到时再请求。等待期间显示原文；如果该段有别的指纹下的较早译文，可以显示它并标注"正在更新"。纠错、撤销、重新抽取术语都走这一条，没有例外。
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
- `sessionsReadInCourse` = 本课程里阅读页停留满 1 分钟的不同日历日数（端侧计算，不上传）。
- `Auto` 下 `sessionsReadInCourse < 3` 时偏保守：结果最多到 `L1_TERMS_KEPT`。
- `Manual(level)` 一律采用用户选的层级，**包括定义、定理段落**（"定义、定理最多到 L1"只约束 `Auto`）；`Tired` 一律 `L0_FULL`。
- 做了摸底（F2）后，"认识"的术语写成 `KNOWN` 作为先验，其余规则不变。

T-17 的表驱动测试和 T-22 的旅程 A 验收共用以上定义。

## 5. 纠错传播（客户端）

原则：**记快照，按快照还原**。撤销不靠"把 `to` 改回 `from`"推算，而是把本次实际改过的每一个绑定原样改回去；译文是否可用一律按第 3 节判断，撤销没有特殊的缓存规则。

记号：本次纠错把术语 `t` 从义项 `from` 改为 `to`。

1. 新建 `Authority.PERSONAL` 的 `Sense`（或选用已有义项）作为 `to`，`Term.chosenSenseId = to`，`CourseSpace.glossaryVersion += 1`。
2. 找出**本课程内、`termId = t` 且 `senseId = from`** 的全部 `TermBinding`。同一 `termId` 绑定到其他义项的绑定（包括同一段落里的另一处）、其他课程的绑定都不动（见 `docs/plan/risks.md` R2）。
3. 对第 2 步的每个绑定，记一条 `BindingChange(segmentId, start, end, before = from, after = to)`，再把它的 `senseId` 改为 `to`。写入 `Correction(fromSenseId = from, toSenseId = to, changes = 这些记录)`。第 1–3 步在同一个数据库事务里完成。
4. 受影响段落的指纹随之改变，按第 3 节的规则显示和请求译文。
5. 撤销：只能撤销该术语**最近一次**未撤销的 `Correction`（更早的按时间倒序逐个撤销）。在同一个事务里：对 `changes` 里的每一条，找到 `(segmentId, start, end)` 对应的绑定，确认它当前的 `senseId == after`，再改为 `before`（任何一条不满足就整个撤销失败并报错，不做部分还原）；`Term.chosenSenseId = fromSenseId`；`glossaryVersion += 1`；`Correction.undone = true`。之后按第 3 节显示：旧指纹下有译文就直接用，没有（比如当时一直在视口外、从未翻译过）就按"需要翻译"处理。
6. 连续纠错：第二次纠错（`to → x`）的第 2 步按 `senseId = to` 查找，能找到第一次改过的绑定；它自己的 `changes` 只记录第二次实际改动的绑定。
7. 性能（应做档，T-28）：第 2–3 步在 1000 段文档上 ≤ 1 s。必做档只要求正确性。

T-20 的用例至少覆盖：
- 同一 `termId` 绑定到其他义项的段落不受影响；其他课程不受影响。
- 一次撤销包含多条 `changes`，其中一条的当前义项与 `after` 不符：撤销失败，所有绑定、`chosenSenseId`、`glossaryVersion` 和 `Correction.undone` 都保持原值。
- 同一份 PDF 导入两门课，在一门课里纠错和撤销，另一门课的绑定和译文不变。
- 同一段落里 `t` 出现两处、分别绑定 `s1`、`s3`：做 `s1 → s3`、`s3 → s4`，再逐次撤销，每一步的绑定组合和指纹都与对应时刻一致，最终回到 `(s1, s3)`。
- 段落一直在视口外，连续纠错后撤销：旧指纹下没有译文时，该段按"需要翻译"处理，滚动到时请求，不报错、不显示错配的译文。
