package app.ferry.core.domain.pdf

import kotlin.math.max
import kotlin.math.min

// 同一行：两个 run 的竖向重叠至少占较矮者高度的一半（上下标也能并进来）
private const val ROW_OVERLAP = 0.5f

// 只由小字号 run（不到相邻行字号的 85%）或不含字母数字的符号组成、又和相邻行竖向重叠的行，并回相邻行
internal const val SCRIPT_SIZE_RATIO = 0.85f

/** 把一页的 run 聚成行（按顶边排序、与本行最高的 run 竖向重叠过半就并入），再把上下标、高符号单独成的行并回去。 */
internal fun clusterRows(runs: List<TextRun>): List<List<TextRun>> {
    val rows = mutableListOf<MutableList<TextRun>>()
    for (run in runs.sortedWith(compareBy<TextRun>({ it.top }, { it.left }))) {
        val row = rows.lastOrNull()?.takeIf { sameRow(it, run) }
        if (row != null) row += run else rows += mutableListOf(run)
    }
    return mergeScriptRows(rows).map { row -> row.sortedBy { it.left } }
}

/** 按顶边排序时，比本行顶得高的上标（如 n′ 的 ′）会单独成行；把这种小字号行并回和它重叠的下一行或上一行。 */
private fun mergeScriptRows(rows: MutableList<MutableList<TextRun>>): List<List<TextRun>> {
    var i = 0
    while (i < rows.size) {
        val row = rows[i]
        val target = listOf(i + 1, i - 1).firstOrNull { j ->
            j in rows.indices && isScriptOf(row, rows[j])
        }
        if (target == null) {
            i++
        } else {
            rows[target].addAll(row)
            rows.removeAt(i)
        }
    }
    return rows
}

/** 上下标（字号明显更小）或根号、大括号这类不含字母数字的高符号，并且和相邻行竖向重叠。 */
private fun isScriptOf(row: List<TextRun>, other: List<TextRun>): Boolean {
    val small = row.maxOf { it.fontSize } < SCRIPT_SIZE_RATIO * other.maxOf { it.fontSize }
    val symbolsOnly = row.none { run -> run.text.any { it.isLetterOrDigit() } }
    val overlap =
        min(row.maxOf { it.bottom }, other.maxOf { it.bottom }) - max(row.minOf { it.top }, other.minOf { it.top })
    return (small || symbolsOnly) && overlap > 0f
}

private fun sameRow(row: List<TextRun>, run: TextRun): Boolean {
    val main = row.maxBy { it.bottom - it.top }
    val overlap = min(main.bottom, run.bottom) - max(main.top, run.top)
    val shorter = min(main.bottom - main.top, run.bottom - run.top)
    return overlap >= ROW_OVERLAP * shorter
}
