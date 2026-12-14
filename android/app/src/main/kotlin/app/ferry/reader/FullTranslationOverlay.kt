package app.ferry.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.ferry.R
import kotlinx.coroutines.withTimeoutOrNull

/** 浮层和段落之间的间隙、离容器左右边的距离。 */
private val POPUP_GAP = 4.dp
private val POPUP_SIDE = 12.dp

/** 浮层最多占容器高度的这个比例，内容更长时在浮层里滚动。 */
private const val POPUP_MAX_HEIGHT_FRACTION = 0.6f

/**
 * 浮层的纵向位置（容器坐标，像素）：默认贴在段落正下方；下方放不下时改到段落上方；上下都放不下时
 * 贴容器底边（盖住段落一部分，但整个浮层仍在容器内）。不移动版面：只算浮层自己的位置。
 */
internal fun fullTranslationTop(
    anchorTop: Int,
    anchorBottom: Int,
    popupHeight: Int,
    containerHeight: Int,
    gap: Int
): Int {
    val below = anchorBottom + gap
    val above = anchorTop - gap - popupHeight
    return when {
        below + popupHeight <= containerHeight -> below
        above >= 0 -> above
        else -> (containerHeight - popupHeight).coerceAtLeast(0)
    }
}

/**
 * 长按：在 Initial 阶段（先于段内的术语链接）判断。按住超过长按时长、没有移动超过 touch slop 才算，
 * 之后把这次手势剩下的事件都消费掉，段内的术语链接就不会再当成一次点击；短按照常交给术语链接。
 */
internal fun Modifier.longPressFirst(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var ended = false
            while (!ended) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                val slop = viewConfiguration.touchSlop
                val moved = change != null && (change.position - down.position).getDistance() > slop
                ended = change == null || change.changedToUpIgnoreConsumed() || change.isConsumed || moved
            }
            true
        }
        if (released == true) return@awaitEachGesture
        onLongPress()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/**
 * 长按全译浮层（t-18-fade-ui.md 第 6 节）：盖在列表上，不推开内容；[anchorTop]、[anchorBottom] 是长按那段
 * 在本容器里的上下边（像素）。点浮层外面任何地方（包括开始滚动）都会关闭；浮层自己吃掉点击。
 * 内容：整段全译（经 AiLabel，带术语使用声明）、"看术语卡"（段内有术语时）、"收起"。
 */
@Composable
internal fun FullTranslationOverlay(
    paragraph: ReaderParagraph,
    anchorTop: Int,
    anchorBottom: Int,
    onIntent: (ReaderIntent) -> Unit
) {
    val dismiss = { onIntent(ReaderIntent.DismissFullTranslation) }
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag(ReaderTags.FULL_TRANSLATION_OUTSIDE)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        dismiss()
                    }
                }
        )
        Layout(content = { FullTranslationCard(paragraph, onIntent) }) { measurables, constraints ->
            val side = POPUP_SIDE.roundToPx()
            val width = (constraints.maxWidth - 2 * side).coerceAtLeast(0)
            val maxHeight = (constraints.maxHeight * POPUP_MAX_HEIGHT_FRACTION).toInt()
            val card = measurables.single().measure(
                Constraints(maxWidth = width, minWidth = width, maxHeight = maxHeight)
            )
            val top =
                fullTranslationTop(anchorTop, anchorBottom, card.height, constraints.maxHeight, POPUP_GAP.roundToPx())
            layout(constraints.maxWidth, constraints.maxHeight) { card.place(side, top) }
        }
    }
}

@Composable
private fun FullTranslationCard(paragraph: ReaderParagraph, onIntent: (ReaderIntent) -> Unit) {
    val firstTerm = paragraph.terms.minByOrNull { it.start }?.termId
    Surface(
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .testTag(ReaderTags.FULL_TRANSLATION)
            // 浮层自己吃掉点击，不穿透到外面那层（那层一碰就关闭）
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                BilingualPart(paragraph.translation, onRetry = { onIntent(ReaderIntent.RetryTranslation) })
                if (paragraph.translation == ParagraphTranslation.Pending) {
                    Text(
                        stringResource(R.string.reader_translating),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (firstTerm != null) {
                    TextButton(
                        onClick = {
                            onIntent(ReaderIntent.DismissFullTranslation)
                            onIntent(ReaderIntent.OpenTerm(firstTerm))
                        },
                        modifier = Modifier.testTag(ReaderTags.FULL_TRANSLATION_TERM)
                    ) { Text(stringResource(R.string.reader_full_translation_term)) }
                }
                TextButton(
                    onClick = { onIntent(ReaderIntent.DismissFullTranslation) },
                    modifier = Modifier.testTag(ReaderTags.FULL_TRANSLATION_CLOSE)
                ) { Text(stringResource(R.string.reader_full_translation_close)) }
            }
        }
    }
}
