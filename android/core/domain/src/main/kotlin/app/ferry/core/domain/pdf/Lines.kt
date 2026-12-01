package app.ferry.core.domain.pdf

import kotlin.math.abs
import kotlin.math.max

/** 行所在的栏：单栏页全是 SINGLE；双栏页分 LEFT / RIGHT，跨过栏缝的通栏行是 FULL。 */
internal enum class Column { SINGLE, FULL, LEFT, RIGHT }

/** 一行文字。band：双栏页里被通栏行隔开的第几段（单栏页恒为 0），同 page + band + column 才算同一股文字流。 */
internal data class Line(
    val page: Int,
    val column: Column,
    val band: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val fontSize: Float,
    val bold: Boolean,
    val monospace: Boolean,
    val font: String
)

internal data class PageLines(val page: PdfPage, val lines: List<Line>)

// 等宽字符至少占 80% 才算代码行（正文里夹几个等宽标识符不算）
private const val MONO_SHARE = 0.8f

// 栏缝只在页面宽度 35%–65% 之间找
private const val GUTTER_FROM = 0.35f
private const val GUTTER_TO = 0.65f

// 行内两个 run 的间隙不小于 0.8 em 才可能是栏缝（两端对齐的词距一般不到 0.5 em）
private const val GUTTER_GAP_EM = 0.8f

// 跨过栏缝的行最多占 25%（通栏标题、图），左右两侧各至少 30% 的行、且不少于 2 行
private const val MAX_CROSSING_SHARE = 0.25f
private const val MIN_SIDE_SHARE = 0.3f
private const val MIN_SIDE_ROWS = 2

// 两个 run 的间隙超过 0.15 em 时补一个空格
private const val SPACE_GAP_EM = 0.15f

/** 把一页的 run 排成阅读顺序的行：先分行，再判断是否双栏；双栏页按"通栏行分段，段内先左栏后右栏"排。 */
internal fun buildLines(page: PdfPage): List<Line> {
    val rows = clusterRows(page.runs.filter { it.text.isNotBlank() })
    val gutter = findGutter(rows, page.width)
        ?: return rows.map { toLine(page.number, Column.SINGLE, 0, it) }
    val out = mutableListOf<Line>()
    val left = mutableListOf<Line>()
    val right = mutableListOf<Line>()
    var band = 0
    fun flush() {
        out += left
        out += right
        left.clear()
        right.clear()
    }
    for (row in rows) {
        if (crosses(row, gutter)) {
            flush()
            out += toLine(page.number, Column.FULL, band, row)
            band++
        } else {
            row.filter { it.right <= gutter }.takeIf { it.isNotEmpty() }
                ?.let { left += toLine(page.number, Column.LEFT, band, it) }
            row.filter { it.right > gutter }.takeIf { it.isNotEmpty() }
                ?.let { right += toLine(page.number, Column.RIGHT, band, it) }
        }
    }
    flush()
    return out
}

/** 栏缝位置：跨过它的行最少的竖线（并列时取离页面中线最近的），再看它是否像真正的栏缝；不是双栏返回 null。 */
private fun findGutter(rows: List<List<TextRun>>, width: Float): Float? {
    val center = width / 2
    val candidates = ((width * GUTTER_FROM).toInt()..(width * GUTTER_TO).toInt()).map { it.toFloat() }
    val best = candidates.minWithOrNull(compareBy({ x -> rows.count { crosses(it, x) } }, { abs(it - center) }))
    return best?.takeIf { isGutter(rows, it) }
}

private fun isGutter(rows: List<List<TextRun>>, x: Float): Boolean {
    val (crossing, open) = rows.partition { crosses(it, x) }
    val need = max(MIN_SIDE_ROWS.toFloat(), MIN_SIDE_SHARE * rows.size)
    val leftRows = open.count { row -> row.any { it.right <= x } }
    val rightRows = open.count { row -> row.any { it.left >= x } }
    return crossing.size <= MAX_CROSSING_SHARE * rows.size && leftRows >= need && rightRows >= need
}

/** 这一行是否跨过竖线 x：有 run 盖住 x，或 x 落在一个窄于栏缝的行内间隙里。 */
private fun crosses(row: List<TextRun>, x: Float): Boolean {
    val spans = row.minOf { it.left } < x && x < row.maxOf { it.right }
    val covered = row.any { it.left < x && x < it.right }
    val gap = row.zipWithNext().firstOrNull { (a, b) -> a.right <= x && x <= b.left }
    val narrowGap = gap != null && gap.second.left - gap.first.right < GUTTER_GAP_EM * dominant(row).fontSize
    return spans && (covered || narrowGap)
}

private fun dominant(runs: List<TextRun>): TextRun = runs.maxBy { it.text.length }

private fun toLine(page: Int, column: Column, band: Int, runs: List<TextRun>): Line {
    val main = dominant(runs)
    val chars = runs.sumOf { it.text.length }
    val boldChars = runs.filter { it.bold }.sumOf { it.text.length }
    val monoChars = runs.filter { it.monospace }.sumOf { it.text.length }
    // 上下边只看正常字号的 run：上下标会让行高忽大忽小，干扰按基线间距判断段间距
    val body = runs.filter { it.fontSize >= SCRIPT_SIZE_RATIO * main.fontSize }
    return Line(
        page = page,
        column = column,
        band = band,
        text = joinRuns(runs, main.fontSize),
        left = runs.minOf { it.left },
        top = body.minOf { it.top },
        right = runs.maxOf { it.right },
        bottom = body.maxOf { it.bottom },
        fontSize = main.fontSize,
        bold = boldChars * 2 >= chars,
        monospace = monoChars >= MONO_SHARE * chars,
        font = main.font
    )
}

private fun joinRuns(runs: List<TextRun>, fontSize: Float): String {
    val out = StringBuilder()
    var previous: TextRun? = null
    for (run in runs) {
        val gap = previous?.let { run.left - it.right } ?: 0f
        val needsSpace = out.isNotEmpty() &&
            gap > SPACE_GAP_EM * fontSize &&
            !out.last().isWhitespace() &&
            !run.text.first().isWhitespace()
        if (needsSpace) out.append(' ')
        out.append(run.text)
        previous = run
    }
    return out.toString()
}
