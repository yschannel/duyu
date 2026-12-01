package app.ferry.core.domain.pdf

// 页眉只在页面顶部 10% 内找，页脚只在底部 10% 内找（实测教材页码在 92.0% 处，8% 的边缘带会漏掉）
private const val HEADER_BAND = 0.1f
private const val FOOTER_BAND = 0.9f

// 同一行的容差（em）；页眉页脚与正文之间至少空出 1 em
private const val ROW_TOLERANCE_EM = 0.5f
private const val MIN_SEPARATION_EM = 1f

// 去掉首尾页码后的文字至少在 2 页的页眉（或页脚）位置出现，才算重复的页眉页脚
private const val MIN_REPEATS = 2

// 只出现一次的页眉（一节只有一两页时）：字号不到正文的 90%、不超过 12 个词也算。页脚不用这条，免得误删脚注
private const val RUNNING_HEAD_SIZE_RATIO = 0.9f
private const val RUNNING_HEAD_MAX_WORDS = 12

private val EDGE_NUMBER = Regex("""^\d{1,4}\s+|\s+\d{1,4}$""")
private val ARABIC_PAGE = Regex("""\d{1,4}""")
private val ROMAN_PAGE = Regex("""(?=[ivxlcdm])m{0,3}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})""")

/**
 * 去掉页眉页脚：页面最上（最下）一整行（双栏页上可能被栏缝切成几段，按整行判断），落在边缘带内、
 * 和正文隔开至少 1 em，并且是单独的页码（阿拉伯或小写罗马数字），或去掉首尾页码后的文字在至少两页的同一位置重复出现；
 * 页眉另外还认"字号比正文小的短行"。
 */
internal fun stripFurniture(pages: List<PageLines>, bodySize: Float): List<PageLines> {
    val headers = pages.map { edgeRow(it, top = true) }
    val footers = pages.map { edgeRow(it, top = false) }
    val headerCounts = repeats(headers)
    val footerCounts = repeats(footers)
    return pages.mapIndexed { i, page ->
        val drop = headers[i].takeIf { isFurniture(it, headerCounts) || isRunningHead(it, bodySize) }.orEmpty() +
            footers[i].takeIf { isFurniture(it, footerCounts) }.orEmpty()
        page.copy(lines = page.lines.filterNot { line -> drop.any { it === line } })
    }
}

private fun rowText(row: List<Line>): String = row.sortedBy { it.left }.joinToString(" ") { it.text }

private fun repeats(rows: List<List<Line>>): Map<String, Int> =
    rows.filter { it.isNotEmpty() }.map { core(rowText(it)) }.groupingBy { it }.eachCount()

private fun isFurniture(row: List<Line>, counts: Map<String, Int>): Boolean {
    if (row.isEmpty()) return false
    val core = core(rowText(row))
    return core.isEmpty() || isPageNumber(core) || (counts[core] ?: 0) >= MIN_REPEATS
}

private fun isRunningHead(row: List<Line>, bodySize: Float): Boolean = row.isNotEmpty() &&
    row.all { it.fontSize < RUNNING_HEAD_SIZE_RATIO * bodySize } &&
    rowText(row).split(' ').size <= RUNNING_HEAD_MAX_WORDS

private fun isPageNumber(text: String): Boolean = ARABIC_PAGE.matches(text) || ROMAN_PAGE.matches(text)

/** 去掉首尾的页码后的文字：`12   Array-Based Lists` 和 `Array-Based Lists   13` 得到同一个值。 */
private fun core(text: String): String {
    var current = normalizeWhitespace(text)
    while (true) {
        val next = current.replace(EDGE_NUMBER, "").trim()
        if (next == current) return current
        current = next
    }
}

/** 页面最上（top = true）或最下的一整行，不满足边缘带和间距条件时返回空。 */
private fun edgeRow(page: PageLines, top: Boolean): List<Line> {
    val lines = page.lines
    if (lines.size < 2) return emptyList()
    val height = page.page.height
    val edge = if (top) lines.minBy { it.top } else lines.maxBy { it.bottom }
    val tolerance = ROW_TOLERANCE_EM * edge.fontSize
    val row = lines.filter {
        if (top) it.top - edge.top <= tolerance else edge.bottom - it.bottom <= tolerance
    }
    val rest = lines.filterNot { line -> row.any { it === line } }
    val inBand = if (top) edge.top <= HEADER_BAND * height else edge.bottom >= FOOTER_BAND * height
    val separation = when {
        rest.isEmpty() -> 0f
        top -> rest.minOf { it.top } - row.maxOf { it.bottom }
        else -> row.minOf { it.top } - rest.maxOf { it.bottom }
    }
    return if (inBand && separation >= MIN_SEPARATION_EM * edge.fontSize) row else emptyList()
}
