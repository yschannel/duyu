package app.ferry.core.domain.pdf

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
 * 段落文字：行与行之间补一个空格；行尾是"字母 + 连字符"、下一行以小写字母开头时视为断词，去掉连字符直接接上；
 * 展开拉丁连字（U+FB00 至 U+FB06，如 fi、ffi 的合字），最后合并空白。
 * 代码块（[isCode]）例外：逐行保留，行与行之间用换行连接，不处理断词；段落 ID 的哈希输入仍按合并空白后的文字算。
 */
internal fun paragraphText(lines: List<Line>): String {
    if (isCode(lines)) {
        return lines.map { expandLigatures(normalizeWhitespace(it.text)) }.filter { it.isNotEmpty() }.joinToString("\n")
    }
    val out = StringBuilder()
    for (line in lines) {
        val text = line.text.trim()
        if (text.isEmpty()) continue
        val hyphenated =
            out.length >= 2 && out.last() == '-' && out[out.length - 2].isLetter() && text.first().isLowerCase()
        when {
            hyphenated -> out.setLength(out.length - 1)
            out.isNotEmpty() -> out.append(' ')
        }
        out.append(text)
    }
    return normalizeWhitespace(expandLigatures(out))
}

/** 多数行是等宽字体的段落是代码块。 */
internal fun isCode(lines: List<Line>): Boolean = lines.count { it.monospace } * 2 > lines.size

private fun expandLigatures(text: CharSequence): String = buildString {
    text.forEach { ch -> append(LIGATURES[ch] ?: ch) }
}
