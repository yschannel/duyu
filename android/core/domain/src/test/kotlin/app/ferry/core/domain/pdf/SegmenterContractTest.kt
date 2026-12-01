package app.ferry.core.domain.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 段落 ID 稳定性、Segment 字段、扫描件与页数上限。 */
class SegmenterContractTest {
    private val pages = listOf(
        page(1) {
            line("1 Introduction", 72f, 100f, size = 16f, bold = true)
            paragraph(140f, "First paragraph of the chapter.")
        },
        page(2) {
            paragraph(100f, "Second page paragraph.", indent = 15f)
        }
    )

    @Test
    fun sameInputTwiceGivesIdenticalSegments() {
        assertEquals(parse(pages), parse(pages))
    }

    private data class MetaCase(val name: String, val meta: DocumentMeta)

    @Test
    fun idsChangeWithCourseOrParserVersionButTextAndPathsDoNot() {
        val base = parse(pages)
        val cases = listOf(
            MetaCase("courseId 不同", testMeta.copy(courseId = "c0ffee00-0000-4000-8000-000000000002")),
            MetaCase("parserVersion 不同", testMeta.copy(parserVersion = 2))
        )
        for (case in cases) {
            val other = parse(pages, case.meta)
            assertEquals(case.name, base.map { it.structurePath to it.text }, other.map { it.structurePath to it.text })
            base.zip(other).forEach { (a, b) -> assertTrue(case.name, a.id != b.id) }
        }
    }

    @Test
    fun segmentFieldsFollowTheContract() {
        val segments = parse(pages)
        segments.forEachIndexed { index, s ->
            val expectedId =
                segmentId(testMeta.parserVersion, testMeta.courseId, testMeta.contentHash, s.structurePath, s.text)
            assertEquals(expectedId, s.id)
            assertEquals(index, s.order)
            assertEquals(testMeta.docId, s.docId)
            assertNull(s.termsExtractedAt)
            assertNotNull(s.bbox)
        }
        assertEquals(listOf(1, 1, 2), segments.map { it.page })
    }

    private data class ScanCase(
        val name: String,
        val textPages: Int,
        val totalPages: Int,
        val expected: SegmentationResult?
    )

    @Test
    fun scannedOrOversizedDocumentsAreUnsupported() {
        val scanned = SegmentationResult.Unsupported(UnsupportedReason.SCANNED)
        val tooMany = SegmentationResult.Unsupported(UnsupportedReason.TOO_MANY_PAGES)
        val cases = listOf(
            ScanCase("全部没有文本层", 0, 3, scanned),
            ScanCase("只有封面有文本", 1, 3, scanned),
            ScanCase("多数页有文本：照常解析", 2, 3, null),
            ScanCase("恰好 $MAX_PAGES 页", MAX_PAGES, MAX_PAGES, null),
            ScanCase("超过 $MAX_PAGES 页", MAX_PAGES + 1, MAX_PAGES + 1, tooMany)
        )
        for (case in cases) {
            val input = (1..case.totalPages).map { n ->
                page(n) {
                    if (n <= case.textPages) {
                        paragraph(100f, "Page $n has a real text layer.", indent = 15f)
                    } else {
                        line("   ", 72f, 100f)
                    }
                }
            }
            val result = PdfSegmenter.segment(input, testMeta)
            if (case.expected == null) {
                assertTrue(case.name, result is SegmentationResult.Parsed)
            } else {
                assertEquals(case.name, case.expected, result)
            }
        }
    }
}
