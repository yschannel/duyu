package app.ferry.core.domain.pdf

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.SegmentRole.BODY
import app.ferry.core.model.SegmentRole.CAPTION
import app.ferry.core.model.SegmentRole.CODE
import app.ferry.core.model.SegmentRole.DEFINITION
import app.ferry.core.model.SegmentRole.FORMULA
import app.ferry.core.model.SegmentRole.HEADING
import app.ferry.core.model.SegmentRole.LIST_ITEM
import app.ferry.core.model.SegmentRole.THEOREM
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
                    y = paragraph(y, "\u2022 First item in a list.")
                    y = paragraph(y, "\u2022 Second item.")
                    y = paragraph(y + 10f, "A data struc-", "ture with e\uFB03cient ops.")
                    // 行尾连字符：拼起来的词在文中别处出现过（structure）才去掉，否则保留（本人决定：不丢原文字符）。
                    // Codex 第 2 轮：前一段以 identifier- 结尾、下一段以 safe 开头，不能影响后面 thread-safe 的判断
                    y = paragraph(y + 10f, "Build identifier-")
                    y = paragraph(y + 10f, "safe use has several prerequisites.")
                    y = paragraph(y + 10f, "Every structure here is", "thread-", "safe by design.")
                    paragraph(y + 10f, "We inter-", "act with data.")
                }
            ),
            listOf(
                Expected(CAPTION, "Figure 1.1: A binary heap.", "ch0/sec0/p1"),
                Expected(LIST_ITEM, "\u2022 First item in a list.", "ch0/sec0/p2"),
                Expected(LIST_ITEM, "\u2022 Second item.", "ch0/sec0/p3"),
                Expected(BODY, "A data structure with efficient ops.", "ch0/sec0/p4"),
                Expected(BODY, "Build identifier-", "ch0/sec0/p5"),
                Expected(BODY, "safe use has several prerequisites.", "ch0/sec0/p6"),
                Expected(BODY, "Every structure here is thread-safe by design.", "ch0/sec0/p7"),
                Expected(BODY, "We inter-act with data.", "ch0/sec0/p8")
            )
        ),
        Case(
            "Chapter N 与章名合并；代码块保留换行；定理、定义；公式与图内碎片",
            listOf(
                page(1) {
                    line("Chapter 3", 72f, 80f, size = 14f)
                    line("Hash Tables", 72f, 110f, size = 17f)
                    var y = paragraph(150f, "A hash table maps keys to slots.")
                    y += 10f
                    line("merge", 72f, y)
                    line("h2", 100f, y, mono = true)
                    line("with", 115f, y)
                    line("h1.left", 140f, y, mono = true)
                    line("or", 180f, y)
                    line("h1.right:", 195f, y, mono = true)
                    y = code(y + 12f, "int hash(Object x) {", "  return x.hashCode();", "}")
                    y = paragraph(y + 6f, "Theorem 3.1. A lookup takes constant expected time.")
                    y = paragraph(y, "Definition 3.2. The load factor is n divided by m.")
                    y = paragraph(y + 10f, "h <= log n .")
                    y = paragraph(y + 10f, "as required.")
                    y = paragraph(y + 10f, "17 26 4")
                    paragraph(y + 10f, "Figure 3.1: A hash table.")
                }
            ),
            listOf(
                Expected(HEADING, "Chapter 3 Hash Tables", "ch1/sec0/p1"),
                Expected(BODY, "A hash table maps keys to slots.", "ch1/sec0/p2"),
                // 行内夹着等宽标识符的正文行不是代码：等宽字符不到 80%
                Expected(BODY, "merge h2 with h1.left or h1.right:", "ch1/sec0/p3"),
                // 代码块按横坐标还原行首缩进（Codex 第 1 轮阻塞 4）
                Expected(CODE, "int hash(Object x) {\n  return x.hashCode();\n}", "ch1/sec0/p4"),
                Expected(THEOREM, "Theorem 3.1. A lookup takes constant expected time.", "ch1/sec0/p5"),
                Expected(DEFINITION, "Definition 3.2. The load factor is n divided by m.", "ch1/sec0/p6"),
                // 不足 3 个单词、含数学符号的行是公式（不翻译）；没有数学符号的短句仍是正文
                Expected(FORMULA, "h <= log n .", "ch1/sec0/p7"),
                Expected(BODY, "as required.", "ch1/sec0/p8"),
                // 图里的纯数字标注不丢，记为 FORMULA
                Expected(FORMULA, "17 26 4", "ch1/sec0/p9"),
                Expected(CAPTION, "Figure 3.1: A hash table.", "ch1/sec0/p10")
            )
        ),
        Case(
            "与正文同字号、不加粗、但换了字体的编号行是标题；列表项的悬挂缩进续行不切开",
            listOf(
                page(1) {
                    paragraph(100f, "Body text set in the serif face fills this line.", right = 540f, size = 10f)
                    line("1.1 Summary", 72f, 125f, font = "Sans")
                    paragraph(145f, "(a) absorb(h): add all the elements of the heap h to this heap,", right = 540f)
                    line("emptying h in the process.", 90f, 157f)
                    paragraph(175f, "After the list.", indent = 15f)
                }
            ),
            listOf(
                Expected(BODY, "Body text set in the serif face fills this line.", "ch0/sec0/p1"),
                Expected(HEADING, "1.1 Summary", "ch0/sec1/p1"),
                Expected(
                    LIST_ITEM,
                    "(a) absorb(h): add all the elements of the heap h to this heap, emptying h in the process.",
                    "ch0/sec1/p2"
                ),
                Expected(BODY, "After the list.", "ch0/sec1/p3")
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
