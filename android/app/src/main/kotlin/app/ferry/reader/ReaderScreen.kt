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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.domain.fade.Density
import app.ferry.term.TermCardState
import app.ferry.term.TermCardView
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** 露出不到一行字的段落不算视口顶部的段落（读者看不到它，切换后不该把它拉回来）。 */
private val TOP_PARAGRAPH_MIN_VISIBLE = 24.dp

/**
 * 阅读页：段落按 readingOrder 放在 LazyColumn 里（只组合视口内的段落），顶部切换原文 / 对照 / 渐隐。
 * 切换模式时把 [ReaderState.anchorSegmentId] 滚回视口顶部（[ScrollRequest]），滚完回报 [ReaderIntent.ScrollHandled]。
 * 模式另存一份在 Activity 的保存状态里，进程重建后交还给新的 ViewModel（[ReaderIntent.RestoreMode]）。
 */
@Composable
fun ReaderScreen(
    state: ReaderState,
    onIntent: (ReaderIntent) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    RestoreModeAfterProcessDeath(state.mode, onIntent)
    RestoreDensityAfterProcessDeath(state.density, state.densityBeforeTired, onIntent)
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
        val fade = state.mode == ReaderMode.FADE
        if (fade && state.density == Density.Tired) TiredBanner(onResume = { onIntent(ReaderIntent.ResumeFade) })
        Box(modifier = Modifier.weight(1f)) {
            when {
                state.loading -> CenteredHint(stringResource(R.string.reader_loading))
                state.paragraphs.isEmpty() -> CenteredHint(stringResource(R.string.reader_empty))
                else -> ParagraphList(state, onIntent, listState)
            }
        }
        if (fade && !state.loading) DensityBar(state, onIntent)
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
            Triple(ReaderMode.BILINGUAL, R.string.reader_mode_bilingual, ReaderTags.MODE_BILINGUAL),
            Triple(ReaderMode.FADE, R.string.reader_mode_fade, ReaderTags.MODE_FADE)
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

    // 切换模式后段落高度变了：按段落 id 找回锚点，放到视口顶部；滚完回报，ViewModel 消费掉这个请求，
    // 之后重建组合（如旋转屏幕）不会再把读者拉回切换时的位置
    LaunchedEffect(state.scrollRequest) {
        val request = state.scrollRequest ?: return@LaunchedEffect
        val index = paragraphs.indexOfFirst { it.segmentId == request.segmentId }
        if (index >= 0) listState.scrollToItem(index)
        val landed = topParagraphIndex(listState.layoutInfo, minVisiblePx)?.let(paragraphs::getOrNull)
        currentOnIntent(ReaderIntent.ScrollHandled(request, landed?.segmentId))
    }

    // 长按全译浮层：滚动就关闭（第 6 节）
    val fullId by rememberUpdatedState(state.fullTranslationId)
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.filter { it }.collect {
            if (fullId != null) currentOnIntent(ReaderIntent.DismissFullTranslation)
        }
    }

    FadeOverviewFrame(state, listState) {
        FullTranslationHost(state, currentOnIntent) { anchorModifier ->
            val endPadding = if (state.mode == ReaderMode.FADE) 16.dp + LEVEL_BAR_WIDTH else 16.dp
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag(ReaderTags.LIST),
                contentPadding = PaddingValues(start = 16.dp, end = endPadding, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(state.paragraphs, key = { it.segmentId }, contentType = { it.role }) { paragraph ->
                    ParagraphItem(
                        paragraph = paragraph,
                        mode = state.mode,
                        modifier = anchorModifier(paragraph),
                        onRetry = { currentOnIntent(ReaderIntent.RetryTranslation) },
                        onTermClick = { currentOnIntent(ReaderIntent.OpenTerm(it)) }
                    )
                }
            }
        }
    }
}

/**
 * 渐隐模式下每段可长按（[longPressFirst]）；打开浮层的那段浅色高亮，并记下它在本容器里的上下边，
 * 浮层按它定位（[FullTranslationOverlay]），盖在列表上、不推开内容。
 */
@Composable
private fun FullTranslationHost(
    state: ReaderState,
    onIntent: (ReaderIntent) -> Unit,
    list: @Composable (anchorModifier: (ReaderParagraph) -> Modifier) -> Unit
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    // 按段落 id 记：换了一段时旧的位置不会被拿来定位
    var anchor by remember { mutableStateOf<Pair<String, Rect>?>(null) }
    val fade = state.mode == ReaderMode.FADE
    val highlight = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = HIGHLIGHT_ALPHA)
    Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        list { paragraph ->
            if (!fade) {
                Modifier
            } else if (paragraph.segmentId == state.fullTranslationId) {
                Modifier.background(highlight).onGloballyPositioned {
                    anchor = paragraph.segmentId to it.boundsInRoot()
                }
            } else {
                Modifier.longPressFirst { onIntent(ReaderIntent.ShowFullTranslation(paragraph.segmentId)) }
            }
        }
        val open = state.fullTranslationId?.let { id -> state.paragraphs.firstOrNull { it.segmentId == id } }
        val bounds = anchor?.takeIf { it.first == open?.segmentId }?.second
        if (fade && open != null && bounds != null) {
            FullTranslationOverlay(
                paragraph = open,
                anchorTop = (bounds.top - origin.y).roundToInt(),
                anchorBottom = (bounds.bottom - origin.y).roundToInt(),
                onIntent = onIntent
            )
        }
    }
}

private const val HIGHLIGHT_ALPHA = 0.6f

/**
 * 渐隐模式下，列表上方是"这一屏 N 段里 M 段读原文"，右边贴着层级条（t-18-fade-ui.md 第 2、4 节）；
 * 两者都按视口内的段落（LazyListState.layoutInfo）随滚动更新。其他模式只有列表，结构不变（列表不会因切换而重建）。
 */
@Composable
private fun FadeOverviewFrame(state: ReaderState, listState: LazyListState, list: @Composable () -> Unit) {
    val fade = state.mode == ReaderMode.FADE
    val viewport by remember(listState) {
        derivedStateOf {
            val items = listState.layoutInfo.visibleItemsInfo
            if (items.isEmpty()) null else items.first().index..items.last().index
        }
    }
    Column {
        if (fade) FadeCountLine(fadeCount(state.paragraphs, viewport?.toList().orEmpty()))
        Box(modifier = Modifier.weight(1f)) {
            list()
            if (fade) {
                val cells = remember(state.paragraphs) { levelBarCells(state.paragraphs) }
                FadeLevelBar(cells, viewport, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

/**
 * 模式存进 Activity 的保存状态（rememberSaveable），不放 SavedStateHandle：后者首次创建时混入启动 Intent 的 extras，
 * 外部应用能借此设置模式（T-16b 的教训）。旋转时 ViewModel 还在，交还的模式被忽略；进程重建后 ViewModel 是新的，
 * 采用它。第一次组合时先取出保存的值，再让 SideEffect 跟着当前模式更新。
 */
@Composable
private fun RestoreModeAfterProcessDeath(mode: ReaderMode, onIntent: (ReaderIntent) -> Unit) {
    var saved by rememberSaveable { mutableStateOf<ReaderMode?>(null) }
    val restored = remember { saved }
    val currentOnIntent by rememberUpdatedState(onIntent)
    LaunchedEffect(Unit) { restored?.let { currentOnIntent(ReaderIntent.RestoreMode(it)) } }
    SideEffect { saved = mode }
}

/** 术语卡从底部弹出；点遮罩或返回键关闭（返回键只关卡）；卡片最高到屏幕高度，再长就在卡里滚动。 */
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
            // 卡片自己吃掉点击，不穿透到遮罩；内容比屏幕高时整张卡可以滚动（T-16b 转入：长原句、长释义、大字号）
            modifier = Modifier
                .safeDrawingPadding()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .verticalScroll(rememberScrollState())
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
