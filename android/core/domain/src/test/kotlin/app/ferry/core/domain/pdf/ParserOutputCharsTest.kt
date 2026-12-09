package app.ferry.core.domain.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 客户端发给 `/v1/terms/extract` 的段落原文里有哪些"特殊字符"（T-14 待办，去处 T-15）：
 * 抽取评测标注时把连字（ﬁ、ﬂ）展开成了普通字母；不换行空格按 Char.isWhitespace 并成普通空格。
 * 所以正文段落发出去时既没有连字、也没有 U+00A0；组合字符和补充平面字符原样保留（偏移按 UTF-16 码元）。
 */
class ParserOutputCharsTest {
    private var top = 100f

    private fun line(text: String): Line {
        val width = text.length * 5f
        return Line(1, Column.SINGLE, 0, text, 72f, top, 72f + width, top + 10f, 10f, false, false, "")
            .also { top += 12f }
    }

    private data class Case(val name: String, val lines: List<String>, val text: String)

    @Test
    fun bodyTextHasNoLigaturesOrNoBreakSpaces() {
        val cases = listOf(
            Case("ﬁ、ﬂ 展开", listOf("the ﬁrst ﬂoor"), "the first floor"),
            Case("ﬀ、ﬃ、ﬄ 展开", listOf("eﬀect, eﬃcient, baﬄe"), "effect, efficient, baffle"),
            Case("不换行空格并成普通空格", listOf("O(n log n) time"), "O(n log n) time"),
            Case("跨行时连字和空白一起处理", listOf("a ﬁnal", " step"), "a final step"),
            Case("组合字符原样保留", listOf("café and naïve"), "café and naïve"),
            Case("补充平面字符原样保留", listOf("let 𝑥 be a key"), "let 𝑥 be a key")
        )
        for (case in cases) {
            top = 100f
            val text = paragraphText(case.lines.map(::line), emptySet())
            assertEquals(case.name, case.text, text)
            assertEquals(case.name, false, text.any { it == ' ' || it in 'ﬀ'..'ﬆ' })
        }
    }
}
