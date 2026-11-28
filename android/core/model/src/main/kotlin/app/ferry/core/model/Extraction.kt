package app.ferry.core.model

/**
 * 一批 `/v1/terms/extract` 的结果（backend-api.md 第 2 节），交给 core/database 的抽取写入类入库
 * （data-model.md 第 6 节"导入的提交单元"第 2 步）。响应里没有 ID：术语、义项按第 1 节的业务唯一键合并。
 *
 * [segmentIds] 是本批请求的全部段落，包括没抽到任何术语的段落，它们也要标为已抽取。
 */
data class TermExtractionBatch(val courseId: String, val segmentIds: List<String>, val terms: List<ExtractedTerm>)

/** [confidence] 是模型对它自己选的义项 `senses[chosenSenseIndex]` 的置信度，不能直接挪给别的义项。 */
data class ExtractedTerm(
    val lemma: String,
    val occurrences: List<TermOccurrence>,
    val senses: List<ExtractedSense>,
    val chosenSenseIndex: Int,
    val confidence: Float
)

/** 偏移是 UTF-16 码元、左闭右开；[surface] 是原文 `text.substring(start, end)`。 */
data class TermOccurrence(val segmentId: String, val start: Int, val end: Int, val surface: String)

data class ExtractedSense(val subjectTag: String, val translation: String, val gloss: String, val authority: Authority)
