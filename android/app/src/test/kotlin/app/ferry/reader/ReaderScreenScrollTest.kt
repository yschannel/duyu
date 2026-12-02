package app.ferry.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.SavedStateHandle
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 验收标准：切换模式后视口顶部仍是同一段落。在 Robolectric 里真实滚动 LazyColumn，再点切换按钮。 */
// 用真实的文字排版量段落高度（与截图测试一致），否则一段三行字只量出 24dp，和真机差太多
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class ReaderScreenScrollTest {
    @get:Rule
    val rule = createComposeRule()

    private val listState = LazyListState()

    private fun launch(count: Int = 300) {
        val vm = ReaderViewModel(
            SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
            FakeReaderSource(sampleParagraphs(count))
        )
        rule.setContent {
            FerryTheme(darkTheme = false) {
                val state by vm.state.collectAsState()
                ReaderScreen(state = state, onIntent = vm::onIntent, listState = listState)
            }
        }
        rule.waitForIdle()
    }

    // 视口顶部的段落 = firstVisibleItemIndex。visibleItemsInfo 还会带上落在顶部 contentPadding 里的上一段，不能取它的第一项
    private fun topKey(): String = rule.runOnIdle { "s${listState.firstVisibleItemIndex}" }

    private fun switchTo(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    @Test
    fun topParagraphSurvivesSwitchingBothWays() {
        launch()
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(120)
        rule.waitForIdle()
        assertEquals("s120", topKey())

        switchTo(ReaderTags.MODE_BILINGUAL)
        assertEquals("s120", topKey())

        switchTo(ReaderTags.MODE_ORIGINAL)
        assertEquals("s120", topKey())
    }

    /** 把视口顶部的段落往上推 [px]，让它只露出下半截。 */
    private fun pushTopParagraphUp(px: Float) {
        rule.runOnIdle { listState.dispatchRawDelta(px) }
        rule.waitForIdle()
    }

    private fun topOffset(): Int = rule.runOnIdle { listState.firstVisibleItemScrollOffset }

    private fun topSize(): Int = rule.runOnIdle {
        listState.layoutInfo.visibleItemsInfo.first { it.index == listState.firstVisibleItemIndex }.size
    }

    /**
     * 真机走查发现：滚动停下时上一段只剩几个像素压在列表顶部，firstVisibleItemIndex 仍算它，
     * 切换后被整段拉回来，读者看到的顶部段落往回跳了一段。几乎看不见的段落不算"顶部段落"。
     */
    @Test
    fun aSliverOfThePreviousParagraphIsNotTheTopParagraph() {
        launch()
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(9)
        val spacing = rule.runOnIdle { listState.layoutInfo.mainAxisItemSpacing }
        pushTopParagraphUp(-(spacing + SLIVER_PX))
        assertEquals("这时 s8 只露出 $SLIVER_PX px", "s8", topKey())

        switchTo(ReaderTags.MODE_BILINGUAL)
        assertEquals("s9", topKey())
        assertEquals(0, topOffset())
    }

    @Test
    fun partlyScrolledParagraphStaysOnTopWhenItGrows() {
        launch()
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(60)
        pushTopParagraphUp(30f)
        assertEquals("s60", topKey())
        assertTrue(topOffset() > 0)

        switchTo(ReaderTags.MODE_BILINGUAL)
        assertEquals("s60", topKey())
    }

    /**
     * 对照模式下停在一段较长段落的中下部，偏移量超过这段在原文模式下的整段高度。
     * 只靠 LazyColumn 按 key 保位置时，切回原文后这段整个滚出视口、顶部变成下一段；必须按锚点滚回来。
     */
    @Test
    fun deepInsideATallParagraphSurvivesShrinking() {
        launch()
        switchTo(ReaderTags.MODE_BILINGUAL)
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(60)
        val bilingualHeight = topSize()
        switchTo(ReaderTags.MODE_ORIGINAL)
        val originalHeight = topSize()
        switchTo(ReaderTags.MODE_BILINGUAL)
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(60)
        assertTrue("s60 在对照模式下应更高", bilingualHeight > originalHeight)

        pushTopParagraphUp((originalHeight + bilingualHeight) / 2f)
        assertEquals("s60", topKey())
        assertTrue(topOffset() > originalHeight)

        switchTo(ReaderTags.MODE_ORIGINAL)
        assertEquals("s60", topKey())
    }

    @Test
    fun chapterSizedDocumentComposesOnlyTheVisibleParagraphs() {
        launch(count = 1384)
        val visible = rule.runOnIdle { listState.layoutInfo.visibleItemsInfo.size }
        assertEquals(1384, rule.runOnIdle { listState.layoutInfo.totalItemsCount })
        assertTrue("只应组合视口内的段落，实际 $visible", visible in 1..30)
    }

    private companion object {
        const val SLIVER_PX = 3f
    }
}
