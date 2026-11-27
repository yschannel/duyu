package app.ferry.core.model

/** 掌握度：Beta 0.1 只用 state，其余字段为 Beta 0.5 的 FSRS 预留。只在端侧计算。 */
data class Mastery(
    val termId: String,
    val state: TermState,
    val stability: Float?,
    val difficulty: Float?,
    val lastReviewAt: Long?
)

enum class TermState { UNSEEN, SEEN, KNOWN, FAMILIAR, USABLE }

/** 出处：Beta 0.1 只有 READING。 */
data class Provenance(
    val id: String,
    val termId: String,
    val kind: ProvenanceKind,
    val docId: String?,
    val segmentId: String?,
    val page: Int?,
    val at: Long
)

enum class ProvenanceKind { READING, LECTURE, ANNOTATION, EXPRESSION }
