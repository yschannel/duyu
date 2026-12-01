package app.ferry.core.domain.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

/** 段落文字拼接的细节：代码块缩进、行尾连字符。 */
class ParagraphTextTest {
    private var top = 100f

    private fun line(text: String, left: Float, mono: Boolean = true, size: Float = 10f): Line {
        val width = text.length * size * 0.5f
        return Line(1, Column.SINGLE, 0, text, left, top, left + width, top + size, size, false, mono, "")
            .also { top += size * 1.2f }
    }

    @Test
    fun codeLabelInSansIsNotIndented() {
        // 教材代码块右上角的类名标签是非等宽小字，不能按它和代码左边的距离补出一大段空格
        val lines = listOf(
            line("Hashing", 300f, mono = false, size = 9f),
            line("int hash(Object x) {", 92f),
            line("return x.hashCode();", 102f),
            line("}", 92f)
        )
        assertEquals("Hashing\nint hash(Object x) {\n  return x.hashCode();\n}", paragraphText(lines, emptySet()))
    }

    private data class HyphenCase(
        val name: String,
        val lines: List<String>,
        val vocabulary: Set<String>,
        val text: String
    )

    @Test
    fun lineEndHyphens() {
        val cases = listOf(
            HyphenCase("拼起来的词出现过：断词", listOf("a struc-", "ture"), setOf("structure"), "a structure"),
            HyphenCase("两半都是出现过的词：复合词", listOf("thread-", "safe code"), setOf("thread", "safe"), "thread-safe code"),
            HyphenCase("都没出现过：按排版断词去掉", listOf("we inter-", "act"), setOf("we"), "we interact")
        )
        for (case in cases) {
            val lines = case.lines.map { line(it, 72f, mono = false) }
            assertEquals(case.name, case.text, paragraphText(lines, case.vocabulary))
        }
    }

    @Test
    fun vocabularySkipsHalvesOfBrokenWords() {
        val lines = listOf("we inter-", "act daily", "on data").map { line(it, 72f, mono = false) }
        assertEquals(setOf("we", "daily", "on", "data"), vocabulary(lines))
    }
}
