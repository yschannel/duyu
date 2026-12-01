package app.ferry.core.domain.pdf

import kotlin.math.abs

// 字号相差超过 0.5pt 或粗细不同算换了样式
private const val STYLE_SIZE_TOLERANCE = 0.5f

// 首行缩进：比本栏左边界多出 0.8 em 以上；与上一行左边界相差 0.5 em 以上才算"新缩进"
private const val INDENT_EM = 0.8f
private const val ALIGN_EM = 0.5f

// 段间距：基线间距比"正常行距"多出 0.35 em 以上。正常行距取全文同流相邻行基线间距（以 em 计，只统计 0.9 到 2.5 em 之间的）
// 的下四分位：段间距、公式上下的空白只会把间距拉大，下四分位基本不受影响；没有样本时按 1.2 em
private const val PARAGRAPH_GAP_EM = 0.35f
private const val PITCH_MIN_EM = 0.9f
private const val PITCH_MAX_EM = 2.5f
private const val DEFAULT_PITCH_EM = 1.2f
private const val QUARTILE = 4

// 以句末标点结尾、并且离本栏右边界还差 2 em 以上的行是段落最后一行
private const val SHORT_LINE_EM = 2f

private val LIST_ITEM = Regex("""^([\u2022\u25E6\u25AA\u2023\u2219\u2013*]\s|\(?\d{1,2}[.)]\s|\([a-z]\)\s)""")

/** 每页每栏的左右边界，用来判断缩进和短行。 */
internal class Margins(lines: List<Line>) {
    private val bounds = lines.groupBy { it.page to it.column }
        .mapValues { (_, group) -> group.minOf { it.left } to group.maxOf { it.right } }

    fun left(line: Line): Float = bounds[line.page to line.column]?.first ?: line.left

    fun right(line: Line): Float = bounds[line.page to line.column]?.second ?: line.right
}

/** 把已经排好阅读顺序的行切成段落；跨栏、跨页时上一行没有句末标点、下一行没有缩进就接成同一段。 */
internal fun groupParagraphs(lines: List<Line>, margins: Margins): List<List<Line>> {
    val pitch = typicalPitch(lines)
    val out = mutableListOf<MutableList<Line>>()
    for (line in lines) {
        val current = out.lastOrNull()
        if (current == null || startsParagraph(current.first(), current.last(), line, margins, pitch)) {
            out += mutableListOf(line)
        } else {
            current += line
        }
    }
    return out
}

/** 正常行距（em）：同一股文字流里相邻两行的基线间距 ÷ 字号，取下四分位。 */
private fun typicalPitch(lines: List<Line>): Float {
    val pitches = lines.zipWithNext()
        .filter { (a, b) -> sameFlow(a, b) && !styleChanged(a, b) }
        .map { (a, b) -> (b.bottom - a.bottom) / a.fontSize }
        .filter { it in PITCH_MIN_EM..PITCH_MAX_EM }
        .sorted()
    return if (pitches.isEmpty()) DEFAULT_PITCH_EM else pitches[pitches.size / QUARTILE]
}

private fun sameFlow(a: Line, b: Line): Boolean = a.page == b.page && a.column == b.column && a.band == b.band

/** cur 是否开始新段落：换样式、列表项或"定理 / 图"标签开头一定断开；其余按是否在同一股文字流里分别判断。 */
private fun startsParagraph(first: Line, prev: Line, cur: Line, margins: Margins, pitch: Float): Boolean {
    val labeled = !cur.monospace && (startsListItem(cur.text) || startsLabeledBlock(cur.text))
    val breaks = if (sameFlow(prev, cur)) {
        breaksWithinFlow(first, prev, cur, margins, pitch)
    } else {
        // 跨栏、跨页：代码块不接；正文在上一行没有句末标点、下一行没有缩进时接成同一段
        cur.monospace || isIndented(cur, margins) || endsSentence(prev.text)
    }
    return styleChanged(prev, cur) || labeled || breaks
}

private fun breaksWithinFlow(first: Line, prev: Line, cur: Line, margins: Margins, pitch: Float): Boolean {
    val gap = (cur.bottom - prev.bottom) / prev.fontSize > pitch + PARAGRAPH_GAP_EM
    val shortLastLine = endsSentence(prev.text) && prev.right < margins.right(prev) - SHORT_LINE_EM * prev.fontSize
    val hangingIndent = startsListItem(first.text) && cur.left > first.left + ALIGN_EM * cur.fontSize
    val newIndent = isIndented(cur, margins) && abs(cur.left - prev.left) > ALIGN_EM * cur.fontSize
    return when {
        gap -> true
        // 代码块：缩进和短行是代码自身的排版，只在出现段间距时断开
        cur.monospace -> false
        // 列表项的续行（悬挂缩进：比列表符号所在行的左边更靠右）只在上一行是收尾的短句时才断开
        hangingIndent -> shortLastLine
        else -> newIndent || shortLastLine
    }
}

private fun isIndented(line: Line, margins: Margins): Boolean =
    line.left - margins.left(line) > INDENT_EM * line.fontSize

private fun styleChanged(a: Line, b: Line): Boolean =
    abs(a.fontSize - b.fontSize) > STYLE_SIZE_TOLERANCE || a.bold != b.bold || a.monospace != b.monospace

internal fun startsListItem(text: String): Boolean = LIST_ITEM.containsMatchIn(text.trimStart())
