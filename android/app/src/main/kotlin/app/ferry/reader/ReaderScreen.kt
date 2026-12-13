package app.ferry.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.term.TermCardState
import app.ferry.term.TermCardView
import kotlinx.coroutines.flow.distinctUntilChanged

/** 露出不到一行字的段落不算视口顶部的段落（读者看不到它，切换后不该把它拉回来）。 */
private val TOP_PARAGRAPH_MIN_VISIBLE = 24.dp

/**
 * 阅读页：段落按 readingOrder 放在 LazyColumn 里（只组合视口内的段落），顶部切换原文 / 对照。
 * 切换模式时把 [ReaderState.anchorSegmentId] 滚回视口顶部（[ScrollRequest]）。
 */
@Composable
fun ReaderScreen(
    state: ReaderState,
    onIntent: (ReaderIntent) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box {
            ReaderContent(state, onIntent, listState)
            state.termCard?.let { TermCardOverlay(it, onIntent) }
        }
    }
}

@Composable
private fun ReaderContent(state: ReaderState, onIntent: (ReaderIntent) -> Unit, listState: LazyListState) {
    Column(modifier = Modifier.safeDrawingPadding()) {
        ReaderHeader(title = state.title, mode = state.mode, onIntent = onIntent)
        state.analysis?.let {
            AnalysisBanner(
                it,
                onRetry = { onIntent(ReaderIntent.RetryAnalysis) },
                onCancel = { onIntent(ReaderIntent.CancelAnalysis) }
            )
        }
        if (state.translationSlow) TranslationSlowBanner(onCancel = { onIntent(ReaderIntent.CancelTranslation) })
        when {
            state.loading -> CenteredHint(stringResource(R.string.reader_loading))
            state.paragraphs.isEmpty() -> CenteredHint(stringResource(R.string.reader_empty))
            else -> ParagraphList(state, onIntent, listState)
        }
    }
}

@Composable
private fun ReaderHeader(title: String, mode: ReaderMode, onIntent: (ReaderIntent) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        val options = listOf(
            Triple(ReaderMode.ORIGINAL, R.string.reader_mode_original, ReaderTags.MODE_ORIGINAL),
            Triple(ReaderMode.BILINGUAL, R.string.reader_mode_bilingual, ReaderTags.MODE_BILINGUAL)
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (option, label, tag) ->
                SegmentedButton(
                    selected = mode == option,
                    onClick = { onIntent(ReaderIntent.SetMode(option)) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    modifier = Modifier.testTag(tag)
                ) { Text(stringResource(label)) }
            }
        }
    }
}

@Composable
private fun ParagraphList(state: ReaderState, onIntent: (ReaderIntent) -> Unit, listState: LazyListState) {
    val paragraphs by rememberUpdatedState(state.paragraphs)
    val currentOnIntent by rememberUpdatedState(onIntent)

    // 上报视口：顶部段落是切换模式时的锚点；视口内的全部段落用于对照模式下按视口请求翻译
    val minVisiblePx = with(LocalDensity.current) { TOP_PARAGRAPH_MIN_VISIBLE.roundToPx() }
    LaunchedEffect(listState, minVisiblePx) {
        snapshotFlow {
            val info = listState.layoutInfo
            topParagraphIndex(info, minVisiblePx) to info.visibleItemsInfo.map { it.index }
        }
            .distinctUntilChanged()
            .collect { (top, visible) ->
                val topId = top?.let(paragraphs::getOrNull)?.segmentId ?: return@collect
                val visibleIds = visible.mapNotNull { paragraphs.getOrNull(it)?.segmentId }
                currentOnIntent(ReaderIntent.ViewportChanged(topId, visibleIds))
            }
    }

    // 切换模式后段落高度变了：按段落 id 找回锚点，放到视口顶部
    LaunchedEffect(state.scrollRequest) {
        val request = state.scrollRequest ?: return@LaunchedEffect
        val index = paragraphs.indexOfFirst { it.segmentId == request.segmentId }
        if (index >= 0) listState.scrollToItem(index)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag(ReaderTags.LIST),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(state.paragraphs, key = { it.segmentId }, contentType = { it.role }) { paragraph ->
            ParagraphItem(
                paragraph = paragraph,
                mode = state.mode,
                onRetry = { currentOnIntent(ReaderIntent.RetryTranslation) },
                onTermClick = { currentOnIntent(ReaderIntent.OpenTerm(it)) }
            )
        }
    }
}

/** 术语卡从底部弹出；点遮罩或返回键关闭。 */
@Composable
private fun TermCardOverlay(card: TermCardState, onIntent: (ReaderIntent) -> Unit) {
    BackHandler { onIntent(ReaderIntent.CloseTermCard) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                onIntent(ReaderIntent.CloseTermCard)
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        TermCardView(
            state = card,
            onJumpToSource = { onIntent(ReaderIntent.JumpToTermSource) },
            onClose = { onIntent(ReaderIntent.CloseTermCard) },
            // 卡片自己吃掉点击，不穿透到遮罩
            modifier = Modifier
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .safeDrawingPadding()
        )
    }
}

private const val SCRIM_ALPHA = 0.32f

@Composable
private fun CenteredHint(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 视口顶部的段落：第一个顶边就在内容顶边（偏移 0，顶部 contentPadding 以下）之下、或被推上去后仍露出超过
 * [minVisiblePx] 的段落。
 * 不直接用 firstVisibleItemIndex：上一段只剩几个像素时它仍算上一段，切换模式后读者看到的顶部会往回跳一段。
 */
internal fun topParagraphIndex(info: LazyListLayoutInfo, minVisiblePx: Int): Int? {
    val items = info.visibleItemsInfo
    return (items.firstOrNull { it.offset >= 0 || it.offset + it.size > minVisiblePx } ?: items.firstOrNull())?.index
}
