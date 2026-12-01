package app.ferry.core.domain.pdf

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.SegmentRole.BODY
import app.ferry.core.model.SegmentRole.FOOTNOTE
import app.ferry.core.model.SegmentRole.HEADING
import org.junit.Assert.assertEquals
import org.junit.Test

/** 阅读顺序启发式的表驱动测试：单栏、双栏、页眉页脚、脚注。标题层级与角色见 StructureTest。 */
class ReadingOrderTest {
    private data class Case(val name: String, val pages: List<PdfPage>, val expected: List<Pair<SegmentRole, String>>)

    private val cases = listOf(
        Case(
            "单栏：标题 + 首行缩进分段",
            listOf(
                page(1) {
                    line("1 Introduction", 72f, 100f, size = 16f, bold = true)
                    val y = paragraph(140f, "Data structures organize data so that operations are", "fast and memory stays small.")
                    paragraph(y, "A second paragraph starts with an indent and", "ends on this line.", indent = 15f)
                }
            ),
            listOf(
                HEADING to "1 Introduction",
                BODY to "Data structures organize data so that operations are fast and memory stays small.",
                BODY to "A second paragraph starts with an indent and ends on this line."
            )
        ),
        Case(
            "单栏：逐词 run、右侧公式编号不被当成第二栏",
            listOf(
                page(1) {
                    wordLine("Binary heaps store items in an array and keep the", 72f, 100f)
                    wordLine("heap property after every update.", 72f, 112f)
                    line("x = y + 1", 250f, 130f)
                    line("(1.1)", 515f, 130f, width = 25f)
                    wordLine("The next paragraph follows the equation.", 87f, 148f)
                }
            ),
            listOf(
                BODY to "Binary heaps store items in an array and keep the heap property after every update.",
                BODY to "x = y + 1 (1.1)",
                BODY to "The next paragraph follows the equation."
            )
        ),
        Case(
            "双栏：通栏标题在前，先左栏后右栏，跨栏段落接上",
            listOf(
                page(1) {
                    line("A Two Column Title", 200f, 60f, size = 16f, bold = true)
                    val y = paragraph(100f, "Left column first paragraph line one", "goes on to finish here.", right = 300f)
                    paragraph(y, "Left second paragraph begins and runs", "until the column ends and", right = 300f, indent = 12f)
                    val r = paragraph(100f, "continues in the right column.", x = 312f, right = 540f)
                    paragraph(r, "Right column has its own paragraph", "with a second line.", x = 312f, indent = 12f)
                }
            ),
            listOf(
                HEADING to "A Two Column Title",
                BODY to "Left column first paragraph line one goes on to finish here.",
                BODY to "Left second paragraph begins and runs until the column ends and continues in the right column.",
                BODY to "Right column has its own paragraph with a second line."
            )
        ),
        Case(
            "页眉页脚：去掉重复页眉和页码，跨页段落接上",
            listOf(
                page(1) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    paragraph(100f, "First page text that ends without", "a period so it continues")
                    line("5", 300f, 750f, size = 9f)
                },
                page(2) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    val y = paragraph(100f, "onto the second page and ends here.")
                    paragraph(y, "Another paragraph on page two.", indent = 15f)
                    line("6", 300f, 750f, size = 9f)
                },
                page(3) {
                    line("Chapter 1. Introduction", 72f, 40f, size = 9f)
                    paragraph(100f, "Third page paragraph.", indent = 15f)
                    line("7", 300f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to "First page text that ends without a period so it continues onto the second page and ends here.",
                BODY to "Another paragraph on page two.",
                BODY to "Third page paragraph."
            )
        ),
        Case(
            "页眉带页码：数字换掉后相同的页眉也去掉",
            listOf(
                page(1) {
                    line("12   Array-Based Lists", 72f, 40f, size = 9f)
                    paragraph(100f, "Page one body.")
                },
                page(2) {
                    line("Array-Based Lists   13", 72f, 40f, size = 9f)
                    paragraph(100f, "Page two body.", indent = 15f)
                }
            ),
            listOf(BODY to "Page one body.", BODY to "Page two body.")
        ),
        Case(
            "脚注：内容流里在前也排到正文之后，不打断跨页段落",
            listOf(
                page(1) {
                    line("1 The note explains the fact.", 72f, 720f, size = 8f)
                    paragraph(100f, "Body text on page one mentions a fact", "that needs a note and keeps going")
                    line("5", 300f, 750f, size = 9f)
                },
                page(2) {
                    paragraph(100f, "on the next page until it ends.")
                    line("6", 300f, 750f, size = 9f)
                }
            ),
            listOf(
                BODY to "Body text on page one mentions a fact that needs a note and keeps going on the next page until it ends.",
                FOOTNOTE to "1 The note explains the fact."
            )
        )
    )

    @Test
    fun ordersSegmentsAsAReaderWould() {
        for (case in cases) {
            val actual = parse(case.pages).map { it.role to it.text }
            assertEquals(case.name, case.expected, actual)
        }
    }
}
