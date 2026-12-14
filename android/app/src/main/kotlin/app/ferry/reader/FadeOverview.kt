package app.ferry.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.domain.fade.FadeLevel

/** 层级条的宽度（t-18-fade-ui.md 第 4 节）。 */
internal val LEVEL_BAR_WIDTH = 8.dp

/** 层级条一格的样子：四个层级、还没抽取（斜纹）、标题 / 代码 / 公式（不参与渐隐，画成底色）。 */
enum class LevelBarCell { L0, L1, L2, L3, UNEXTRACTED, ORIGINAL_ONLY }

/** 一格 = 本章一段，按阅读顺序。层级来自 [ReaderParagraph.fadeLevel]（decideFadeLevel 算出），这里只换成格子。 */
internal fun levelBarCells(paragraphs: List<ReaderParagraph>): List<LevelBarCell> = paragraphs.map { p ->
    when {
        p.role in ORIGINAL_ONLY_ROLES -> LevelBarCell.ORIGINAL_ONLY
        else -> when (p.fadeLevel) {
            null -> LevelBarCell.UNEXTRACTED
            FadeLevel.L0_FULL -> LevelBarCell.L0
            FadeLevel.L1_TERMS_KEPT -> LevelBarCell.L1
            FadeLevel.L2_GLOSSED -> LevelBarCell.L2
            FadeLevel.L3_ORIGINAL -> LevelBarCell.L3
        }
    }
}

/** 顶部计数：[counted] = 可见的、能算出层级的正文段数；[original] = 其中显示为 L2、L3（读原文）的段数。 */
data class FadeCount(val counted: Int, val original: Int)

/** 第 7 节第 7 条：不含标题、代码、公式和未抽取段；[visible] 是视口内的段落下标，越界的忽略。 */
internal fun fadeCount(paragraphs: List<ReaderParagraph>, visible: Collection<Int>): FadeCount {
    val counted = visible.mapNotNull(paragraphs::getOrNull)
        .filter { it.role !in ORIGINAL_ONLY_ROLES && it.fadeLevel != null }
    val original = counted.count { it.fadeLevel == FadeLevel.L2_GLOSSED || it.fadeLevel == FadeLevel.L3_ORIGINAL }
    return FadeCount(counted.size, original)
}

/** 层级条画了什么（给测试读）：读屏不读自定义属性，层级条对读屏仍是装饰。 */
data class LevelBarState(val cells: List<LevelBarCell>, val viewport: IntRange?)

val LevelBarKey = SemanticsPropertyKey<LevelBarState>("LevelBar")

/** "这一屏 N 段里 M 段读原文"；这一屏没有能算出层级的正文段时不显示。 */
@Composable
internal fun FadeCountLine(count: FadeCount) {
    if (count.counted == 0) return
    Text(
        text = stringResource(R.string.reader_fade_count, count.counted, count.original),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
    )
}

/** 第 4 节：L0 最深、L3 最浅，四种颜色亮度拉开（不只靠色相）。颜色取自草图 t-18-c-sketch.html。 */
private val LEVEL_COLORS = mapOf(
    LevelBarCell.L0 to Color(0xFF1D4E89),
    LevelBarCell.L1 to Color(0xFF4F79AD),
    LevelBarCell.L2 to Color(0xFF9DB4D2),
    LevelBarCell.L3 to Color(0xFFDCE3EC)
)
private val STRIPE_LIGHT = Color(0xFFF3F0E9)
private val STRIPE_DARK = Color(0xFFC9C3B6)

/**
 * 右侧层级条：一格一段，描边框标出视口内的段落（[viewport]）。只用来看：不可点、不可拖，读屏跳过
 * （clearAndSetSemantics 只留测试标签和 [LevelBarKey]）。
 */
@Composable
internal fun FadeLevelBar(cells: List<LevelBarCell>, viewport: IntRange?, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val frame = MaterialTheme.colorScheme.onBackground
    Canvas(
        modifier = modifier
            .width(LEVEL_BAR_WIDTH)
            .fillMaxHeight()
            .clearAndSetSemantics {
                testTag = ReaderTags.LEVEL_BAR
                this[LevelBarKey] = LevelBarState(cells, viewport)
            }
    ) {
        if (cells.isEmpty()) return@Canvas
        val cellHeight = size.height / cells.size
        cells.forEachIndexed { i, cell ->
            val top = i * cellHeight
            when (cell) {
                LevelBarCell.UNEXTRACTED -> drawStripes(top, cellHeight)
                LevelBarCell.ORIGINAL_ONLY -> drawRect(track, Offset(0f, top), Size(size.width, cellHeight))
                else -> drawRect(LEVEL_COLORS.getValue(cell), Offset(0f, top), Size(size.width, cellHeight))
            }
        }
        viewport?.let { range ->
            val stroke = 1.5.dp.toPx()
            val first = range.first.coerceIn(0, cells.lastIndex)
            val last = range.last.coerceIn(first, cells.lastIndex)
            drawRect(
                frame,
                topLeft = Offset(stroke / 2, first * cellHeight + stroke / 2),
                size = Size(size.width - stroke, (last - first + 1) * cellHeight - stroke),
                style = Stroke(stroke)
            )
        }
    }
}

/** 还没抽取的段落：斜纹格。 */
private fun DrawScope.drawStripes(top: Float, height: Float) {
    drawRect(STRIPE_LIGHT, Offset(0f, top), Size(size.width, height))
    val step = 3.dp.toPx()
    clipRect(top = top, bottom = top + height) {
        var x = -height
        while (x < size.width) {
            drawLine(STRIPE_DARK, Offset(x, top + height), Offset(x + height, top), strokeWidth = step / 2)
            x += step
        }
    }
}
