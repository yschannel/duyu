package app.ferry.core.model

/** 纠错记录：seq 本机单调递增，决定"最近一次"。 */
data class Correction(
    val id: String,
    val courseId: String,
    val termId: String,
    val fromSenseId: String,
    val toSenseId: String,
    val changes: List<BindingChange>,
    val createdAt: Long,
    val seq: Long,
    val undone: Boolean
)

/** 本次纠错实际改动的一个绑定，撤销时按它原样还原（义项和置信度）。 */
data class BindingChange(
    val segmentId: String,
    val start: Int,
    val end: Int,
    val beforeSenseId: String,
    val afterSenseId: String,
    val beforeConfidence: Float,
    val afterConfidence: Float
)
