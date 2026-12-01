package app.ferry.importer

import app.ferry.core.domain.pdf.DocumentMeta
import app.ferry.core.domain.pdf.PARSER_VERSION
import app.ferry.core.domain.pdf.PdfSegmenter
import app.ferry.core.domain.pdf.SegmentationResult
import app.ferry.core.domain.pdf.sha256Hex

/** 一次解析的结果：contentHash 和 parserVersion 是 Document 业务唯一键的一部分（data-model.md 第 1 节），T-15 入库时用。 */
data class PdfParse(val contentHash: String, val parserVersion: Int, val pageCount: Int, val result: SegmentationResult)

/** 端侧 PDF 解析入口：字节 → 段落列表。不入库、不翻译（属于 T-15）。 */
class PdfImporter(private val extractor: PdfTextExtractor) {
    fun parse(bytes: ByteArray, docId: String, courseId: String): PdfParse {
        val meta = DocumentMeta(docId, courseId, sha256Hex(bytes), PARSER_VERSION)
        return when (val extraction = extractor.extract(bytes)) {
            is PdfExtraction.Pages -> PdfParse(
                meta.contentHash,
                meta.parserVersion,
                extraction.pages.size,
                PdfSegmenter.segment(extraction.pages, meta)
            )
            is PdfExtraction.Unsupported -> PdfParse(
                meta.contentHash,
                meta.parserVersion,
                0,
                SegmentationResult.Unsupported(extraction.reason)
            )
        }
    }
}
