package app.ferry.core.database

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.Document
import app.ferry.core.model.Segment

/** 导入结果：新建了文档，或按业务唯一键找到了已有文档（这时什么都没写）。 */
sealed interface ImportResult {
    val docId: String

    data class Created(override val docId: String) : ImportResult

    data class Existing(override val docId: String) : ImportResult
}

/**
 * 导入原文的事务写入类（data-model.md 第 6 节"导入的提交单元"第 1 步，ADR-0003 D4）。
 * 段落 ID 的生成和 PDF 解析由 T-10 负责，这里只负责落库。事务经 [writeTransaction]。
 */
class ImportWriter(private val db: FerryDatabase) {
    /** 解析之前先查：同一门课、同一文件、同一解析版本已经导入过，就不用再解析。 */
    suspend fun findDocument(courseId: String, contentHash: String, parserVersion: Int): Document? =
        db.documentDao().findByKey(courseId, contentHash, parserVersion)?.toModel()

    /**
     * 在一个事务里写入 [document] 和它的全部 [segments]；中途失败则什么都不写。
     * 业务唯一键已存在时返回 [ImportResult.Existing]，不新建文档、不写段落。
     * 段落必须属于 [document]、尚未抽取（termsExtractedAt == null）、坐标是有限值，否则抛
     * [IllegalArgumentException]，且在开事务之前就拒绝。
     */
    suspend fun importDocument(document: Document, segments: List<Segment>): ImportResult {
        require(segments.all { it.docId == document.id }) { "segments must belong to document ${document.id}" }
        require(segments.all { it.termsExtractedAt == null }) { "imported segments must not be extracted yet" }
        val documentRow = document.toEntity()
        val segmentRows = segments.map { it.toEntity() }
        return db.writeTransaction {
            val existing = db.documentDao().findByKey(document.courseId, document.contentHash, document.parserVersion)
            if (existing != null) {
                ImportResult.Existing(existing.id)
            } else {
                db.documentDao().insert(documentRow)
                db.segmentDao().insertAll(segmentRows)
                ImportResult.Created(document.id)
            }
        }
    }
}
