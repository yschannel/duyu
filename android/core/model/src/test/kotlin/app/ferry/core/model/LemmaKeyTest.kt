package app.ferry.core.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LemmaKeyTest {
    // data-model.md 第 1 节、ADR-0003 D11：转小写（Locale.ROOT）、合并连续空白、去首尾空白
    private val cases = listOf(
        "binary heap" to "binary heap",
        "Binary Heap" to "binary heap",
        "BINARY   HEAP" to "binary heap",
        "  binary heap  " to "binary heap",
        "binary\theap\n" to "binary heap",
        "binary\u00A0heap" to "binary heap",
        "binary\u00A0 \u3000heap" to "binary heap",
        "\u202Fbinary heap\u2007" to "binary heap",
        "red-black tree" to "red-black tree",
        "\uD835\uDC65 value" to "\uD835\uDC65 value",
        "" to "",
        "   " to ""
    )

    @Test
    fun normalizesLikeTheContract() {
        for ((input, expected) in cases) {
            assertEquals("input=${input.map { it.code }}", expected, lemmaKey(input))
        }
    }

    @Test
    fun ignoresDefaultLocale() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            assertEquals("title", lemmaKey("TITLE"))
        } finally {
            Locale.setDefault(saved)
        }
    }
}
