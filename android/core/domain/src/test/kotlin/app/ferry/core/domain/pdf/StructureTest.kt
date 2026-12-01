package app.ferry.core.domain.pdf

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.SegmentRole.BODY
import app.ferry.core.model.SegmentRole.CAPTION
import app.ferry.core.model.SegmentRole.HEADING
import app.ferry.core.model.SegmentRole.LIST_ITEM
import org.junit.Assert.assertEquals
import org.junit.Test

/** 标题层级 → structurePath、段落角色、文本清理的表驱动测试。 */
class StructureTest {
    private data class Expected(val role: SegmentRole, val text: String, val path: String)

    private data class Case(val name: String, val pages: List<PdfPage>, val expected: List<Expected>)

    private val cases = listOf(
        Case(
            "带编号的三级标题：一级进 ch，二级及更深进 sec，段落在各自节内从 p1 计",
            listOf(
                page(1) {
                    line("1 Introduction", 72f, 100f, size = 16f, bold = true)
                    paragraph(130f, "Intro text.")
                    line("1.1 Background", 72f, 160f, size = 12f, bold = true)
                    paragraph(185f, "Background text.")
                    line("1.1.1 Detail", 72f, 215f, bold = true)
                    paragraph(235f, "Detail text.")
                    line("2 Next Chapter", 72f, 270f, size = 16f, bold = true)
                    paragraph(300f, "Next text.")
                }
            ),
            listOf(
                Expected(HEADING, "1 Introduction", "ch1/sec0/p1"),
                Expected(BODY, "Intro text.", "ch1/sec0/p2"),
                Expected(HEADING, "1.1 Background", "ch1/sec1/p1"),
                Expected(BODY, "Background text.", "ch1/sec1/p2"),
                Expected(HEADING, "1.1.1 Detail", "ch1/sec2/p1"),
                Expected(BODY, "Detail text.", "ch1/sec2/p2"),
                Expected(HEADING, "2 Next Chapter", "ch2/sec0/p1"),
                Expected(BODY, "Next text.", "ch2/sec0/p2")
            )
        ),
        Case(
            "无编号标题按字号定级；第一个标题之前的段落记在 ch0",
            listOf(
                page(1) {
                    paragraph(80f, "Front matter line.")
                    line("Preface", 72f, 110f, size = 16f, bold = true)
                    paragraph(140f, "Why this book.")
                    line("Audience", 72f, 170f, size = 12f, bold = true)
                    paragraph(195f, "Students.")
                }
            ),
            listOf(
                Expected(BODY, "Front matter line.", "ch0/sec0/p1"),
                Expected(HEADING, "Preface", "ch1/sec0/p1"),
                Expected(BODY, "Why this book.", "ch1/sec0/p2"),
                Expected(HEADING, "Audience", "ch1/sec1/p1"),
                Expected(BODY, "Students.", "ch1/sec1/p2")
            )
        ),
        Case(
            "图注、列表项、连字符断词与连字",
            listOf(
                page(1) {
                    var y = paragraph(100f, "Figure 1.1: A binary heap.")
                    y = paragraph(y, "• First item in a list.")
                    y = paragraph(y, "• Second item.")
                    paragraph(y + 10f, "A data struc-", "ture with eﬃcient ops.")
                }
            ),
            listOf(
                Expected(CAPTION, "Figure 1.1: A binary heap.", "ch0/sec0/p1"),
                Expected(LIST_ITEM, "• First item in a list.", "ch0/sec0/p2"),
                Expected(LIST_ITEM, "• Second item.", "ch0/sec0/p3"),
                Expected(BODY, "A data structure with efficient ops.", "ch0/sec0/p4")
            )
        )
    )

    @Test
    fun assignsRolesAndStructurePaths() {
        for (case in cases) {
            val actual = parse(case.pages).map { Expected(it.role, it.text, it.structurePath) }
            assertEquals(case.name, case.expected, actual)
        }
    }
}
