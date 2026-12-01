package app.ferry.importer

import app.ferry.core.domain.pdf.MAX_PAGES
import app.ferry.core.domain.pdf.PARSER_VERSION
import app.ferry.core.domain.pdf.SegmentationResult
import app.ferry.core.domain.pdf.UnsupportedReason
import app.ferry.core.domain.pdf.sha256Hex
import app.ferry.core.model.SegmentRole
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** PdfBox 适配层 + 纯 Kotlin 启发式的端到端用例：真的生成 PDF 字节，再解析回来。 */
@RunWith(RobolectricTestRunner::class)
class PdfImporterTest {
    private val importer = PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication()))
    private val courseId = "c0ffee00-0000-4000-8000-000000000001"

    private fun parse(bytes: ByteArray) = importer.parse(bytes, "doc-1", courseId)

    @Test
    fun textPdfBecomesOrderedSegments() {
        val bytes = TestPdfs.textPdf(listOf(TestPdfs.samplePage("1 Arrays"), TestPdfs.samplePage("2 Lists")))
        val parsed = parse(bytes)
        assertEquals(sha256Hex(bytes), parsed.contentHash)
        assertEquals(PARSER_VERSION, parsed.parserVersion)
        assertEquals(2, parsed.pageCount)
        val segments = (parsed.result as SegmentationResult.Parsed).segments
        val body = "Arrays store elements in contiguous memory so that indexing takes constant time."
        val second = "Linked lists trade that speed for cheap insertion."
        assertEquals(
            listOf(
                Triple(SegmentRole.HEADING, "1 Arrays", 1),
                Triple(SegmentRole.BODY, body, 1),
                Triple(SegmentRole.BODY, second, 1),
                Triple(SegmentRole.HEADING, "2 Lists", 2),
                Triple(SegmentRole.BODY, body, 2),
                Triple(SegmentRole.BODY, second, 2)
            ),
            segments.map { Triple(it.role, it.text, it.page) }
        )
        assertEquals(listOf("ch1/sec0/p1", "ch1/sec0/p2", "ch1/sec0/p3"), segments.take(3).map { it.structurePath })
    }

    @Test
    fun parsingTheSameBytesTwiceGivesTheSameIds() {
        val bytes = TestPdfs.textPdf(listOf(TestPdfs.samplePage("1 Arrays")))
        val first = (parse(bytes).result as SegmentationResult.Parsed).segments.map { it.id }
        val second = (parse(bytes).result as SegmentationResult.Parsed).segments.map { it.id }
        assertEquals(first, second)
    }

    @Test
    fun pagesWithoutContentStreamStillCount() {
        // Codex 第 1 轮阻塞 1：第 1 页没有 /Contents，第 2 页有正文
        val bytes = TestPdfs.textPdf(listOf(emptyList(), TestPdfs.samplePage("1 Arrays")))
        val parsed = parse(bytes)
        assertEquals(2, parsed.pageCount)
        val segments = (parsed.result as SegmentationResult.Parsed).segments
        assertEquals(setOf(2), segments.map { it.page }.toSet())
    }

    @Test
    fun runsDrawnRightToLeftOnOneBaselineStaySeparate() {
        // Codex 第 1 轮阻塞 3：同一基线、同一字体，先画右栏再画左栏，不能拼成一个 run（修复前得到 "Right one.Left one." 这样的行）。
        // 拆开以后两栏各是一段：先左栏、再右栏
        val lines = listOf("one", "two", "three").flatMapIndexed { i, word ->
            val y = 700f - i * 12f
            listOf(PdfLine("Right $word.", 365f, y), PdfLine("Left $word.", 72f, y))
        }
        val segments = (parse(TestPdfs.textPdf(listOf(lines))).result as SegmentationResult.Parsed).segments
        assertEquals(
            listOf("Left one. Left two. Left three.", "Right one. Right two. Right three."),
            segments.map { it.text }
        )
    }

    private data class Case(val name: String, val bytes: () -> ByteArray, val reason: UnsupportedReason)

    @Test
    fun unsupportedFilesReturnAReasonInsteadOfThrowing() {
        val cases = listOf(
            Case("扫描件：整页只有图形", { TestPdfs.imageOnlyPdf(3) }, UnsupportedReason.SCANNED),
            Case(
                "超过 $MAX_PAGES 页",
                { TestPdfs.textPdf(List(MAX_PAGES + 1) { TestPdfs.samplePage("1 Arrays") }) },
                UnsupportedReason.TOO_MANY_PAGES
            ),
            Case(
                "需要密码才能打开",
                { TestPdfs.textPdf(listOf(TestPdfs.samplePage("1 Arrays")), password = "secret") },
                UnsupportedReason.ENCRYPTED
            ),
            Case("不是 PDF", { "plain text, not a pdf".toByteArray() }, UnsupportedReason.UNREADABLE),
            // Codex 第 1 轮：页面的 /B 是整数时 PdfBox 抛 ClassCastException，也要返回结果而不是抛出
            Case(
                "页面字典损坏",
                { TestPdfs.textPdf(listOf(TestPdfs.samplePage("1 Arrays")), corruptBeads = true) },
                UnsupportedReason.UNREADABLE
            )
        )
        for (case in cases) {
            val result = parse(case.bytes()).result
            assertEquals(case.name, SegmentationResult.Unsupported(case.reason), result)
        }
    }
}
