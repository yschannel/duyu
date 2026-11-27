package app.ferry.core.model

/** 译文：能不能用只看 bindingFingerprint 是否等于段落当前指纹（data-model.md 第 3 节）。 */
data class Translation(
    val segmentId: String,
    val bindingFingerprint: String,
    val text: String,
    val termUsage: List<TermUsage>,
    val flags: List<SuspectFlag>,
    val confidence: Float,
    val modelId: String,
    val promptVersion: String,
    val isOffline: Boolean,
    val createdAt: Long
)

data class TermUsage(val termId: String, val source: String, val usedTranslation: String, val matched: Boolean)

/** 偏移是 UTF-16 码元、左闭右开：source* 对段落原文，target* 对译文。 */
data class SuspectFlag(
    val kind: SuspectKind,
    val sourceStart: Int,
    val sourceEnd: Int,
    val targetStart: Int?,
    val targetEnd: Int?,
    val detail: String,
    val alternatives: List<String>
)

enum class SuspectKind {
    LOW_CONFIDENCE_TERM,
    TERM_MISMATCH,
    NUMBER,
    UNIT,
    NEGATION,
    MODAL,
    COMPARISON,
    FORMULA_ALTERED
}
