package app.ferry.core.domain.pdf

import kotlin.math.roundToInt

// 脚注：在页面下 25% 内、字号不超过正文的 85%，并且在本页最后一行正常字号文字的下方（公式里的小字号上下标不算）
private const val FOOTNOTE_ZONE = 0.75f
private const val FOOTNOTE_SIZE_RATIO = 0.85f

// 脚注号最多 2 个字符（1、12、*、†）
private const val MAX_MARKER_CHARS = 2

// 正文字号按 0.5pt 取整后统计字数最多的那个；没有文字时的兜底值
private const val SIZE_BUCKETS_PER_PT = 2
private const val DEFAULT_BODY_SIZE = 10f

/** 一个待输出的段落：若干行 + 是否是脚注。 */
internal data class Block(val lines: List<Line>, val footnote: Boolean)

/** 正文字体：字数最多的字体名（拿不到字体名时为空）。 */
internal fun bodyFont(lines: List<Line>): String =
    lines.groupBy { it.font }.maxByOrNull { (_, group) -> group.sumOf { it.text.length } }?.key.orEmpty()

/** 正文字号：字数最多的字号。 */
internal fun bodyFontSize(lines: List<Line>): Float = lines
    .groupBy { (it.fontSize * SIZE_BUCKETS_PER_PT).roundToInt() }
    .maxByOrNull { (_, group) -> group.sumOf { it.text.length } }
    ?.let { (bucket, _) -> bucket.toFloat() / SIZE_BUCKETS_PER_PT }
    ?: DEFAULT_BODY_SIZE

/**
 * 按阅读顺序排出全部段落：先把各页的脚注行拿出来，正文行跨页切段；
 * 某页的脚注排在"含该页最后一行正文的段落"之后，所以脚注不会打断跨页的段落。
 */
internal fun orderBlocks(pages: List<PageLines>, bodySize: Float): List<Block> {
    val heights = pages.associate { it.page.number to it.page.height }
    val all = pages.flatMap { it.lines }
    val lastBodyBottom = all.filter { it.fontSize > FOOTNOTE_SIZE_RATIO * bodySize }
        .groupBy { it.page }.mapValues { (_, lines) -> lines.maxOf { it.bottom } }
    val (notes, body) = all.partition {
        isFootnoteLine(it, heights.getValue(it.page), bodySize) && it.top >= (lastBodyBottom[it.page] ?: 0f)
    }
    val margins = Margins(all)
    val paragraphs = groupParagraphs(body, margins)
    val notesByPage = notes.groupBy { it.page }
        .mapValues { (_, lines) -> attachMarkers(groupParagraphs(lines, margins)) }
    val anchor = footnoteAnchors(pages.map { it.page.number }, paragraphs)

    val out = mutableListOf<Block>()
    fun emitNotesAnchoredAt(index: Int) {
        notesByPage.keys.sorted().filter { anchor.getValue(it) == index }
            .forEach { page -> notesByPage.getValue(page).forEach { out += Block(it, footnote = true) } }
    }
    emitNotesAnchoredAt(-1)
    paragraphs.forEachIndexed { index, lines ->
        out += Block(lines, footnote = false)
        emitNotesAnchoredAt(index)
    }
    return out
}

/** 只有脚注号（如上标的 1、*）的段落并进它后面的那条脚注：脚注号整个高于脚注正文时会单独成行。 */
private fun attachMarkers(notes: List<List<Line>>): List<List<Line>> {
    val out = mutableListOf<List<Line>>()
    var pending: List<Line> = emptyList()
    for (note in notes) {
        if (isMarkerOnly(note)) {
            pending = pending + note
        } else {
            out += pending + note
            pending = emptyList()
        }
    }
    if (pending.isNotEmpty()) out += pending
    return out
}

private fun isMarkerOnly(note: List<Line>): Boolean =
    note.joinToString("") { it.text }.trim().let { it.length <= MAX_MARKER_CHARS && it.none { ch -> ch.isLetter() } }

private fun isFootnoteLine(line: Line, pageHeight: Float, bodySize: Float): Boolean =
    line.top > FOOTNOTE_ZONE * pageHeight && line.fontSize <= FOOTNOTE_SIZE_RATIO * bodySize

/** 每页的脚注挂在哪个正文段落之后：该页（或之前最近一页）最后一行正文所在的段落；之前都没有正文时为 -1。 */
private fun footnoteAnchors(pageNumbers: List<Int>, paragraphs: List<List<Line>>): Map<Int, Int> {
    val lastOnPage = mutableMapOf<Int, Int>()
    paragraphs.forEachIndexed { index, lines -> lines.forEach { lastOnPage[it.page] = index } }
    var carry = -1
    return pageNumbers.sorted().associateWith { page ->
        carry = lastOnPage[page] ?: carry
        carry
    }
}
