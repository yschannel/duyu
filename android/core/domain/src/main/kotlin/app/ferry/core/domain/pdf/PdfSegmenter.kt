package app.ferry.core.domain.pdf

object PdfSegmenter {
    fun segment(pages: List<PdfPage>, meta: DocumentMeta): SegmentationResult = TODO("T-10")
}

fun sha256Hex(bytes: ByteArray): String = TODO("T-10")

fun segmentIdInput(parserVersion: Int, courseId: String, contentHash: String, path: String, text: String): String =
    TODO("T-10")

fun segmentId(parserVersion: Int, courseId: String, contentHash: String, path: String, text: String): String =
    TODO("T-10")
