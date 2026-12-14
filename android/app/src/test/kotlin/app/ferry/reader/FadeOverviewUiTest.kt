package app.ferry.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 右侧层级条与顶部计数在真实布局里：随滚动更新、只在渐隐模式出现、读屏跳过、不可点。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FadeOverviewUiTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var listState: LazyListState
    private var mode by mutableStateOf(ReaderMode.FADE)

    /** 前 40 段 L0，后 40 段 L3，最后 10 段还没抽取；第 0 段是标题。 */
    private val chapter = List(90) { i ->
        val level = when {
            i >= 80 -> null
            i < 40 -> FadeLevel.L0_FULL
            else -> FadeLevel.L3_ORIGINAL
        }
        ReaderParagraph(
            segmentId = "s$i",
            text = "Paragraph $i of the chapter.",
            role = if (i == 0) SegmentRole.HEADING else SegmentRole.BODY,
            translation = if (level == null) ParagraphTranslation.Analyzing else ParagraphTranslation.Pending,
            unmasteredTerms = if (level == null) null else 0,
            fadeLevel = level
        )
    }

    private fun launch() {
        rule.setContent {
            listState = rememberLazyListState()
            FerryTheme(darkTheme = false) {
                ReaderScreen(
                    state = ReaderState(loading = false, paragraphs = chapter, mode = mode),
                    onIntent = {},
                    listState = listState
                )
            }
        }
        rule.waitForIdle()
    }

    private fun bar(): SemanticsNodeInteraction = rule.onNodeWithTag(ReaderTags.LEVEL_BAR, useUnmergedTree = true)

    private fun barState(): LevelBarState = bar().fetchSemanticsNode().config[LevelBarKey]

    private fun visibleRange(): IntRange = rule.runOnIdle {
        val items = listState.layoutInfo.visibleItemsInfo
        items.first().index..items.last().index
    }

    private fun scrollTo(index: Int) {
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(index)
        rule.waitForIdle()
    }

    @Test
    fun `层级条一格一段，视口框跟着滚动`() {
        launch()
        assertEquals(levelBarCells(chapter), barState().cells)
        assertEquals(visibleRange(), barState().viewport)
        scrollTo(60)
        assertTrue("滚动后视口框要框住第 60 段", 60 in checkNotNull(barState().viewport))
        assertEquals(visibleRange(), barState().viewport)
    }

    @Test
    fun `层级条是装饰：读屏读不到文字、不可点`() {
        launch()
        val config = bar().fetchSemanticsNode().config
        assertNull(config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(config.getOrNull(SemanticsProperties.Text))
        assertFalse(config.contains(SemanticsActions.OnClick))
    }

    @Test
    fun `顶部计数随滚动更新`() {
        launch()
        val top = visibleRange()
        val expected = fadeCount(chapter, top.toList())
        assertEquals(0, expected.original)
        rule.onNodeWithText("这一屏 ${expected.counted} 段里 0 段读原文").assertExists()

        scrollTo(50)
        val after = fadeCount(chapter, visibleRange().toList())
        assertEquals("滚到 L3 区域后全是读原文的段", after.counted, after.original)
        rule.onNodeWithText("这一屏 ${after.counted} 段里 ${after.original} 段读原文").assertExists()
    }

    @Test
    fun `原文和对照模式下没有层级条和计数`() {
        launch()
        for (other in listOf(ReaderMode.ORIGINAL, ReaderMode.BILINGUAL)) {
            mode = other
            rule.waitForIdle()
            bar().assertDoesNotExist()
            rule.onNodeWithText("段读原文", substring = true).assertDoesNotExist()
        }
    }
}
