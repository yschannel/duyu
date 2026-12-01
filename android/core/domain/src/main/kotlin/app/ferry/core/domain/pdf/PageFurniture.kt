package app.ferry.core.domain.pdf

import kotlin.math.abs

// 页眉只在页面顶部 10% 内找，页脚只在底部 10% 内找（实测教材页码在 92.0% 处，8% 的边缘带会漏掉）
private const val HEADER_BAND = 0.1f
private const val FOOTER_BAND = 0.9f

// 同一行的容差（em）；页眉页脚与正文之间至少空出 1 em
private const val ROW_TOLERANCE_EM = 0.5f
private const val MIN_SEPARATION_EM = 1f

// 去掉首尾页码后的文字、或"页码 − 页序"的差值，要和另一页一致，并且落在同一位置，才算页眉页脚。
// 排版引擎把页眉页脚放在固定基线上，所以基线只容 0.25 em；横向对齐容 1 em（页码位数不同时宽度会变）
private const val BASELINE_TOLERANCE_EM = 0.25f
private const val ALIGN_TOLERANCE_EM = 1f

// 页眉页脚不会比正文大，也不加粗（页首的加粗或大号文字是标题，不能删）
private const val MAX_FURNITURE_SIZE_RATIO = 1.05f

// 只出现一次的页眉（一节只有一两页时）：字号不到正文的 90%、不超过 12 个词，并且落在别的页已确认的页眉位上
private const val RUNNING_HEAD_SIZE_RATIO = 0.9f
private const val RUNNING_HEAD_MAX_WORDS = 12

private val EDGE_NUMBER = Regex("""^\d{1,4}\s+|\s+\d{1,4}$""")
private val ARABIC_PAGE = Regex("""\d{1,4}""")
private val ROMAN_PAGE = Regex("""(?=[ivxlcdm])m{0,3}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})""")
private val ROMAN_VALUES = mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100, 'd' to 500, 'm' to 1000)

/**
 * 去掉页眉页脚。候选是页面最上（最下）一整行（双栏页上可能被栏缝切成几段，按整行判断）：落在边缘带内、和正文隔开至少 1 em、
 * 不加粗、字号不超过正文的 1.05 倍。候选要有跨页佐证才删（拿不准就保留，不丢原文），佐证都要求另一页的边缘行落在同一位置：
 * - 单独的页码：数值减去页序的差和另一页相同（单页文档的页码会留下，记为 FORMULA）；
 * - 去掉首尾页码后的文字和另一页相同；
 * - 页眉另认：字号比正文小的短行，落在其他页已确认的页眉位上（一节只有一页时的节标题页眉）。
 */
internal fun stripFurniture(pages: List<PageLines>, bodySize: Float): List<PageLines> {
    val eligible = { row: List<Line> ->
        row.filter { !it.bold && it.fontSize <= MAX_FURNITURE_SIZE_RATIO * bodySize }.takeIf { it.size == row.size }
            .orEmpty()
    }
    val headers = pages.map { eligible(edgeRow(it, top = true)) }
    val footers = pages.map { eligible(edgeRow(it, top = false)) }
    val headerDrop = confirm(pages, headers, bodySize, runningHeads = true)
    val footerDrop = confirm(pages, footers, bodySize, runningHeads = false)
    return pages.mapIndexed { i, page ->
        val drop = headers[i].takeIf { headerDrop[i] }.orEmpty() + footers[i].takeIf { footerDrop[i] }.orEmpty()
        page.copy(lines = page.lines.filterNot { line -> drop.any { it === line } })
    }
}

/**
 * 逐页判断边缘行是否确认为页眉页脚：至少另有一页的边缘行内容一致（同一页码序列，或去掉页码后文字相同），
 * 并且落在同一位置（[sameSlot]）。
 */
private fun confirm(
    pages: List<PageLines>,
    rows: List<List<Line>>,
    bodySize: Float,
    runningHeads: Boolean
): List<Boolean> {
    val keys = rows.mapIndexed { i, row -> furnitureKey(row, pages[i].page.number) }
    val slot = { i: Int, j: Int -> i != j && sameSlot(rows[i], pages[i], rows[j], pages[j]) }
    val confirmed = rows.indices.map { i ->
        keys[i] != null &&
            rows.indices.any { j -> keys[j] == keys[i] && slot(i, j) }
    }
    if (!runningHeads) return confirmed
    return rows.indices.map { i ->
        confirmed[i] || isRunningHeadShape(rows[i], bodySize) && rows.indices.any { j -> confirmed[j] && slot(i, j) }
    }
}

/** 跨页比较用的内容：单独的页码记为"页码 − 页序"，其余记为去掉首尾页码后的文字；空行返回 null。 */
private fun furnitureKey(row: List<Line>, pageNumber: Int): String? {
    if (row.isEmpty()) return null
    val core = core(rowText(row))
    val offset = pageOffset(core, pageNumber)
    return when {
        offset != null -> "#$offset"
        core.isEmpty() -> null
        else -> "=$core"
    }
}

/**
 * 两页的边缘行落在同一位置：基线（底边）相差不超过 0.25 em，横向左边、右边或中线对齐（1 em 内）；
 * 奇偶页不同时也接受左右镜像（偶数页靠左、奇数页靠右的页眉页码）。
 */
private fun sameSlot(a: List<Line>, pageA: PageLines, b: List<Line>, pageB: PageLines): Boolean {
    val em = a.first().fontSize
    if (abs(a.maxOf { it.bottom } - b.maxOf { it.bottom }) > BASELINE_TOLERANCE_EM * em) return false
    val tolerance = ALIGN_TOLERANCE_EM * em
    val aLeft = a.minOf { it.left }
    val aRight = a.maxOf { it.right }
    val aligned = { left: Float, right: Float ->
        abs(aLeft - left) <= tolerance ||
            abs(aRight - right) <= tolerance ||
            abs((aLeft + aRight) - (left + right)) / 2 <= tolerance
    }
    val bLeft = b.minOf { it.left }
    val bRight = b.maxOf { it.right }
    val width = pageA.page.width
    val oppositeParity = (pageA.page.number - pageB.page.number) % 2 != 0
    return aligned(bLeft, bRight) || oppositeParity && aligned(width - bRight, width - bLeft)
}

/** 单独的页码（阿拉伯或小写罗马数字）返回"页码 − 页序"，其余返回 null。 */
private fun pageOffset(core: String, pageNumber: Int): Int? = when {
    ARABIC_PAGE.matches(core) -> core.toInt() - pageNumber
    core.isNotEmpty() && ROMAN_PAGE.matches(core) -> romanValue(core) - pageNumber
    else -> null
}

private fun romanValue(text: String): Int {
    val values = text.map { ROMAN_VALUES.getValue(it) }
    return values.indices.sumOf { i -> if (i + 1 < values.size && values[i] < values[i + 1]) -values[i] else values[i] }
}

private fun isRunningHeadShape(row: List<Line>, bodySize: Float): Boolean = row.isNotEmpty() &&
    row.all { it.fontSize < RUNNING_HEAD_SIZE_RATIO * bodySize } &&
    rowText(row).split(' ').size <= RUNNING_HEAD_MAX_WORDS

private fun rowText(row: List<Line>): String = row.sortedBy { it.left }.joinToString(" ") { it.text }

/** 去掉首尾的页码后的文字：`12   Array-Based Lists` 和 `Array-Based Lists   13` 得到同一个值；单独的页码原样返回。 */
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
