package app.ferry.core.model

/** 文档：业务唯一键 (courseId, contentHash, parserVersion)。 */
data class Document(
    val id: String,
    val courseId: String,
    val title: String,
    val source: DocSource,
    val contentHash: String,
    val parserVersion: Int,
    val pageCount: Int,
    val importedAt: Long
)

enum class DocSource { PDF_TEXT }

/** 段落：id 是内容哈希（data-model.md 第 1 节），termsExtractedAt == null 表示尚未抽取术语。 */
data class Segment(
    val id: String,
    val docId: String,
    val order: Int,
    val structurePath: String,
    val role: SegmentRole,
    val text: String,
    val page: Int,
    val bbox: BBox?,
    val termsExtractedAt: Long?
)

enum class SegmentRole { BODY, HEADING, DEFINITION, THEOREM, CAPTION, CODE, FORMULA, FOOTNOTE, LIST_ITEM }

data class BBox(val left: Float, val top: Float, val right: Float, val bottom: Float)
