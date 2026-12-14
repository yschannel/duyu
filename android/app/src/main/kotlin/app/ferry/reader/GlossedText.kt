package app.ferry.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min

/** L2 行高是字号的这么多倍（t-18-fade-ui.md 第 3 节"约 2.15 倍"），多出来的空白全放在字的上方给注释用。 */
private const val GLOSSED_LINE_HEIGHT = 2.15f

/** 注释字号（第 3 节：10–11sp）。 */
private val GLOSS_FONT_SIZE = 11.sp

/** 字形顶端到基线的距离约为字号的这么多倍（常见西文字体的上伸部）；注释的底边放在这里。 */
private const val GLYPH_ASCENT = 0.95f

/** 同一行两个注释之间至少留这么宽。 */
private val GLOSS_GAP = 4.dp

/** 一个注释想放的位置：[center] 是它下面术语的水平中心，[width] 是注释排出来的宽度（同一行内）。 */
data class GlossSlot(val center: Float, val width: Float)

/**
 * 同一行的注释从左到右排开，返回每个注释的左边 x（与 [slots] 同序）：先各自对准术语中心、不出 [0, lineWidth]，
 * 和左边的注释挤了就往右让；再从右往左扫一遍，被推出右边界的整组往左推回。实在放不下时从左边界起排、允许重叠。
 */
internal fun placeGlosses(slots: List<GlossSlot>, lineWidth: Float, gap: Float): List<Float> {
    val order = slots.indices.sortedBy { slots[it].center }
    val lefts = FloatArray(slots.size)
    var prevRight = Float.NEGATIVE_INFINITY
    for (i in order) {
        val width = slots[i].width
        val wanted = (slots[i].center - width / 2).coerceIn(0f, max(0f, lineWidth - width))
        lefts[i] = max(wanted, prevRight + gap)
        prevRight = lefts[i] + width
    }
    var nextLeft = Float.POSITIVE_INFINITY
    for (i in order.reversed()) {
        val limit = if (nextLeft.isInfinite()) lineWidth else nextLeft - gap
        lefts[i] = max(0f, min(lefts[i], limit - slots[i].width))
        nextLeft = lefts[i]
    }
    return lefts.toList()
}

/** 要注音的术语：有注释、区间在原文内且非空、和前一处不重叠的，按位置排好。 */
internal fun glossedSpans(text: String, spans: List<TermSpan>): List<TermSpan> {
    var lastEnd = 0
    return spans.filter { it.gloss != null }.sortedBy { it.start }.filter { span ->
        val ok = span.start >= lastEnd && span.start < span.end && span.end <= text.length
        if (ok) lastEnd = span.end
        ok
    }
}

/** 读屏用的文字（画出来的注释读屏读不到）：把注释用全角括号接在术语后面，如"sift up（上滤）"。 */
internal fun glossedDescription(text: String, spans: List<TermSpan>): String = buildString {
    var cursor = 0
    for (span in glossedSpans(text, spans)) {
        append(text, cursor, span.end)
        append('（').append(span.gloss).append('）')
        cursor = span.end
    }
    append(text, cursor, text.length)
}

/** L2 的排版：行高拉到约 2.15 倍，多出的空白放在字的上方（第一行上方也留），注释画在这块空白里。 */
internal fun glossedLineStyle(base: TextStyle): TextStyle = base.copy(
    lineHeight = base.fontSize * GLOSSED_LINE_HEIGHT,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Bottom, LineHeightStyle.Trim.None)
)

/**
 * 带术语标记的文字：[marks] 里每个区间画点状下划线（Compose 的 TextDecoration 没有点状），有 gloss 的在术语正上方
 * 画注释（第 9 节：onTextLayout 拿位置，drawBehind 里用 TextMeasurer 画）。术语跨行时每段都画下划线，
 * 注释放在最宽的那一段上方。点击由 [text] 里的链接负责，这里只画。
 */
@Composable
internal fun MarkedText(text: AnnotatedString, marks: List<TermSpan>, style: TextStyle, modifier: Modifier = Modifier) {
    val markColor = MaterialTheme.colorScheme.tertiary
    val glossStyle = TextStyle(fontSize = GLOSS_FONT_SIZE, color = MaterialTheme.colorScheme.primary)
    val measurer = rememberTextMeasurer()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = style,
        color = MaterialTheme.colorScheme.onBackground,
        onTextLayout = { layout = it },
        modifier = modifier.drawBehind {
            val result = layout ?: return@drawBehind
            if (result.layoutInput.text.text != text.text) return@drawBehind
            drawMarks(result, marks, markColor)
            drawGlosses(result, marks, GlossPaint(measurer, glossStyle, style.fontSize.toPx()))
        }
    )
}

private class Piece(val line: Int, val left: Float, val right: Float, val baseline: Float)

private class GlossPaint(val measurer: TextMeasurer, val style: TextStyle, val fontPx: Float)

/** 术语 [start, end) 在每一行上的那一段（跨行时有多段）。 */
private fun pieces(layout: TextLayoutResult, start: Int, end: Int): List<Piece> {
    val length = layout.layoutInput.text.length
    if (start < 0 || start >= end || end > length) return emptyList()
    return (layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)).mapNotNull { line ->
        val s = max(start, layout.getLineStart(line))
        val e = min(end, layout.getLineEnd(line, visibleEnd = true))
        if (s >= e) {
            null
        } else {
            Piece(line, layout.getBoundingBox(s).left, layout.getBoundingBox(e - 1).right, layout.getLineBaseline(line))
        }
    }
}

private fun DrawScope.drawMarks(layout: TextLayoutResult, marks: List<TermSpan>, color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
    val below = 2.dp.toPx()
    for (mark in marks) {
        for (p in pieces(layout, mark.start, mark.end)) {
            val y = p.baseline + below
            drawLine(color, Offset(p.left, y), Offset(p.right, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        }
    }
}

private fun DrawScope.drawGlosses(layout: TextLayoutResult, marks: List<TermSpan>, paint: GlossPaint) {
    val placed = marks.mapNotNull { mark ->
        val gloss = mark.gloss ?: return@mapNotNull null
        val piece = pieces(layout, mark.start, mark.end).maxByOrNull { it.right - it.left } ?: return@mapNotNull null
        val measured = paint.measurer.measure(AnnotatedString(gloss), paint.style)
        Triple(piece, GlossSlot((piece.left + piece.right) / 2, measured.size.width.toFloat()), measured)
    }
    for ((_, group) in placed.groupBy { it.first.line }) {
        val lefts = placeGlosses(group.map { it.second }, size.width, GLOSS_GAP.toPx())
        group.forEachIndexed { i, (piece, _, measured) ->
            val bottom = piece.baseline - paint.fontPx * GLYPH_ASCENT
            val top = max(layout.getLineTop(piece.line), bottom - measured.size.height)
            drawText(measured, topLeft = Offset(lefts[i], top))
        }
    }
}
