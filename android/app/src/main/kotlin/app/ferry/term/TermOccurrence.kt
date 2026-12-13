package app.ferry.term

import app.ferry.reader.ReaderParagraph

/**
 * 阅读出处：本文档里 [termId] 按阅读顺序第一次出现的绑定（本人 12/13 决定，不新增 DAO 查询）。
 * [paragraphs] 是阅读页已经按 readingOrder 读出的段落和绑定；段内取起点最小的一处。越界的绑定跳过。
 */
fun firstOccurrence(paragraphs: List<ReaderParagraph>, termId: String): TermSourceRef? {
    for (paragraph in paragraphs) {
        val span = paragraph.terms
            .filter { it.termId == termId && it.start >= 0 && it.start < it.end && it.end <= paragraph.text.length }
            .minByOrNull { it.start }
            ?: continue
        return TermSourceRef(paragraph.segmentId, paragraph.page, sentenceAround(paragraph.text, span.start, span.end))
    }
    return null
}

/** 中文句末标点直接断句；英文句末标点后面要跟空白才算（"3.14"、"e.g." 中间的点不断句）。 */
private const val CJK_TERMINATORS = "。！？"
private const val LATIN_TERMINATORS = ".!?"

private fun endsSentenceAt(text: String, i: Int): Boolean {
    val ch = text[i]
    if (ch in CJK_TERMINATORS) return true
    return ch in LATIN_TERMINATORS && (i + 1 == text.length || text[i + 1].isWhitespace())
}

/** [start, end) 所在的句子（含句末标点、去掉首尾空白）；整段没有句末标点时就是整段。 */
fun sentenceAround(text: String, start: Int, end: Int): String {
    var from = start
    while (from > 0 && !endsSentenceAt(text, from - 1)) from--
    var to = maxOf(end, start + 1).coerceAtMost(text.length)
    while (to < text.length && !endsSentenceAt(text, to - 1)) to++
    return text.substring(from, to).trim()
}
