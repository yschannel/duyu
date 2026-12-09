package app.ferry.importer

import app.ferry.core.database.ImportWriter
import app.ferry.core.domain.pdf.PARSER_VERSION
import app.ferry.core.domain.pdf.SegmentationResult
import app.ferry.core.domain.pdf.UnsupportedReason
import app.ferry.core.domain.pdf.sha256Hex
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** 一次导入的结果。 */
sealed interface ImportOutcome {
    /** 文档可以打开了：新导入（[created]）或按业务唯一键找到了已有的文档。 */
    data class Opened(val docId: String, val created: Boolean) : ImportOutcome

    /** 解析器认定暂不支持（扫描件、页数过多、加密、损坏），什么都没写。 */
    data class Unsupported(val reason: UnsupportedReason) : ImportOutcome

    /** 文件超过大小上限，没有读完、没有解析。 */
    data object TooLarge : ImportOutcome

    /** 读不出文件内容（被移走、没有权限等）。 */
    data object ReadFailed : ImportOutcome
}

/**
 * 导入原文（data-model.md 第 6 节第 1 步）：先按 (courseId, contentHash, parserVersion) 查已有文档，
 * 有就直接打开、不再解析；没有就解析，在一个事务里写入文档和全部段落（termsExtractedAt = null）。
 * 术语抽取不在这里做，由阅读页打开文档时的 [TermAnalyzer] 续跑。
 */
class DocumentImporter(
    private val writer: ImportWriter,
    private val pdf: PdfImporter,
    private val newId: () -> String,
    private val now: () -> Long,
    private val parseDispatcher: CoroutineDispatcher
) {
    suspend fun import(bytes: ByteArray, fileName: String, courseId: String): ImportOutcome {
        val existing = writer.findDocument(courseId, sha256Hex(bytes), PARSER_VERSION)
            ?: return parseAndWrite(bytes, fileName, courseId)
        return ImportOutcome.Opened(existing.id, created = false)
    }

    private suspend fun parseAndWrite(bytes: ByteArray, fileName: String, courseId: String): ImportOutcome {
        val docId = newId()
        val parse = withContext(parseDispatcher) { pdf.parse(bytes, docId, courseId) }
        return when (val result = parse.result) {
            is SegmentationResult.Unsupported -> ImportOutcome.Unsupported(result.reason)
            is SegmentationResult.Parsed -> {
                val document = Document(
                    id = docId,
                    courseId = courseId,
                    title = documentTitle(fileName),
                    source = DocSource.PDF_TEXT,
                    contentHash = parse.contentHash,
                    parserVersion = parse.parserVersion,
                    pageCount = parse.pageCount,
                    importedAt = now()
                )
                // 两次导入同时进行时，后提交的一次会在事务里撞上业务唯一键，拿到先写入的那份
                val written = writer.importDocument(document, result.segments)
                ImportOutcome.Opened(written.docId, created = written.docId == docId)
            }
        }
    }
}

private const val PDF_SUFFIX = ".pdf"
private const val FALLBACK_TITLE = "PDF"

/** 文件名去掉 `.pdf` 后缀（不分大小写）作为文档标题；去掉后为空时保留原名，原名也为空时用 "PDF"。 */
internal fun documentTitle(fileName: String): String {
    val name = fileName.trim()
    val stem = if (name.endsWith(PDF_SUFFIX, ignoreCase = true)) name.dropLast(PDF_SUFFIX.length) else name
    return stem.ifEmpty { name }.ifEmpty { FALLBACK_TITLE }
}
