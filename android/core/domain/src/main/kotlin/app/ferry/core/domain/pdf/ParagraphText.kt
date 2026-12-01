package app.ferry.core.domain.pdf

import kotlin.math.roundToInt

private val WORD = Regex("""\p{L}+""")

private const val SENTENCE_END = ".!?:"
private const val CLOSERS = ")]\"'\u201D\u2019"

private val LIGATURES = mapOf(
    '\uFB00' to "ff",
    '\uFB01' to "fi",
    '\uFB02' to "fl",
    '\uFB03' to "ffi",
    '\uFB04' to "ffl",
    '\uFB05' to "st",
    '\uFB06' to "st"
)

internal fun endsSentence(text: String): Boolean {
    val last = text.trimEnd().trimEnd { it in CLOSERS }.lastOrNull() ?: return false
    return last in SENTENCE_END
}

/**
 * 段落文字：行与行之间补一个空格；展开拉丁连字（U+FB00 至 U+FB06，如 fi、ffi 的合字），最后合并空白。
 * 行尾是"字母 + 连字符"、下一行以小写字母开头时，按本文档别处出现过的词（[vocabulary]）判断：拼起来的词出现过 → 断词，
 * 去掉连字符；否则前后两半都出现过 → 复合词，保留连字符（`thread-safe` 不会变成 `threadsafe`）；都不满足 → 当作排版断词去掉
 * （`inter-act` → `interact`，教材里绝大多数行尾连字符是断词）。
 * 代码块（[isCode]）例外：逐行保留，行与行之间用换行连接，行首缩进按横坐标还原；段落 ID 的哈希输入仍按合并空白后的文字算。
 */
internal fun paragraphText(lines: List<Line>, vocabulary: Set<String>): String {
    if (isCode(lines)) return codeText(lines)
    val out = StringBuilder()
    for (line in lines) {
        val text = expandLigatures(line.text.trim())
        if (text.isEmpty()) continue
        val hyphenated =
            out.length >= 2 && out.last() == '-' && out[out.length - 2].isLetter() && text.first().isLowerCase()
        when {
            hyphenated && wordBreak(out, text, vocabulary) -> out.setLength(out.length - 1)
            hyphenated -> Unit
            out.isNotEmpty() -> out.append(' ')
        }
        out.append(text)
    }
    return normalizeWhitespace(out.toString())
}

/**
 * 文档里出现过的词（只取字母串、转小写），用来判断行尾连字符是不是断词。
 * 被行尾连字符切开的两半（以连字符结尾那行的最后一个词、紧接着下一行的第一个词）不算，否则每个断词的两半都会"出现过"。
 */
internal fun vocabulary(lines: List<Line>): Set<String> {
    val words = mutableSetOf<String>()
    var afterBreak = false
    for (line in lines) {
        val text = expandLigatures(line.text).trimEnd()
        val found = WORD.findAll(text).map { it.value.lowercase() }.toMutableList()
        val breaks = text.length >= 2 && text.last() == '-' && text[text.length - 2].isLetter()
        if (afterBreak && found.isNotEmpty()) found.removeAt(0)
        if (breaks && found.isNotEmpty()) found.removeAt(found.lastIndex)
        words += found
        afterBreak = breaks
    }
    return words
}

private fun wordBreak(before: CharSequence, after: String, vocabulary: Set<String>): Boolean {
    val head = WORD.findAll(before.subSequence(0, before.length - 1)).lastOrNull()?.value.orEmpty().lowercase()
    val tail = WORD.find(after)?.value.orEmpty().lowercase()
    return head + tail in vocabulary || head !in vocabulary || tail !in vocabulary
}

/**
 * 代码块：等宽行的行首补空格还原缩进，空格宽度取等宽行"宽度 ÷ 字数"的中位数（等宽字体每个字一样宽）。
 * 混在代码块里的非等宽行（如右上角的类名标签）不补缩进。
 */
private fun codeText(lines: List<Line>): String {
    val rows = lines.map { it to expandLigatures(normalizeWhitespace(it.text)) }.filter { (_, t) -> t.isNotEmpty() }
    val mono = rows.filter { (line, _) -> line.monospace }
    val widths = mono.map { (line, t) -> (line.right - line.left) / t.length }.sorted()
    val charWidth = if (widths.isEmpty()) 0f else widths[widths.size / 2]
    val base = mono.minOfOrNull { (line, _) -> line.left } ?: 0f
    return rows.joinToString("\n") { (line, t) ->
        val indent = if (line.monospace && charWidth > 0f) ((line.left - base) / charWidth).roundToInt() else 0
        " ".repeat(indent) + t
    }
}

/** 多数行是等宽字体的段落是代码块。 */
internal fun isCode(lines: List<Line>): Boolean = lines.count { it.monospace } * 2 > lines.size

private fun expandLigatures(text: CharSequence): String = buildString {
    text.forEach { ch -> append(LIGATURES[ch] ?: ch) }
}
