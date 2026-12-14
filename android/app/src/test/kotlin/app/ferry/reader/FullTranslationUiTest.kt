package app.ferry.reader

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import app.ferry.ui.theme.FerryTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 长按全译浮层（t-18-fade-ui.md 第 6 节）：长按任一段打开；浮层经 AiLabel，版面不移动，离底太近时到段落上方；
 * 滚动、点外面、点"收起"都关闭；长按和段内术语的点击不互相抢手势。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FullTranslationUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val all = mutableListOf<ReaderIntent>()
    private val intents get() = all.filterNot { it is ReaderIntent.ViewportChanged || it is ReaderIntent.ScrollHandled }

    private fun text(i: Int) =
        "Paragraph $i: a binary heap is a complete binary tree that satisfies the heap property, " +
            "so the key of every node is at least the key of its parent."

    private fun paragraph(i: Int) = ReaderParagraph(
        segmentId = "s$i",
        text = text(i),
        role = SegmentRole.BODY,
        translation = ParagraphTranslation.Ready("第 $i 段的全译。", "deepseek-chat", "translate.v1", 0),
        fingerprint = "fp$i",
        terms = listOf(TermSpan("heap", 15, 26, gloss = "二叉堆")),
        unmasteredTerms = 1,
        fadeLevel = FadeLevel.L2_GLOSSED
    )

    private val paragraphs = List(8) { paragraph(it) }
    private var shown by mutableStateOf(ReaderState())
    private lateinit var listState: LazyListState
    private lateinit var scope: CoroutineScope

    private fun launch(open: String? = null) {
        shown = ReaderState(
            loading = false,
            paragraphs = paragraphs,
            mode = ReaderMode.FADE,
            density = Density.Manual(FadeLevel.L2_GLOSSED),
            fullTranslationId = open
        )
        rule.setContent {
            listState = rememberLazyListState()
            scope = rememberCoroutineScope()
            FerryTheme(darkTheme = false) {
                ReaderScreen(state = shown, onIntent = { all += it }, listState = listState)
            }
        }
        rule.waitForIdle()
    }

    private fun open(id: String?) {
        shown = shown.copy(fullTranslationId = id)
        rule.waitForIdle()
    }

    private fun paragraphNode(i: Int) = rule.onNodeWithText(text(i), useUnmergedTree = true)

    private fun SemanticsNodeInteraction.charCenter(offset: Int): Offset {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().getBoundingBox(offset).center
    }

    @Test
    fun `长按一段发出 ShowFullTranslation，不弹术语卡`() {
        launch()
        paragraphNode(1).performTouchInput { longClick(Offset(width - 4f, height - 4f)) }
        rule.waitForIdle()
        assertEquals(listOf<ReaderIntent>(ReaderIntent.ShowFullTranslation("s1")), intents)
    }

    @Test
    fun `长按段内术语只打开浮层，短按术语只弹术语卡`() {
        launch()
        val node = paragraphNode(1)
        val term = node.charCenter(17)
        node.performTouchInput { longClick(term) }
        rule.waitForIdle()
        assertEquals(listOf<ReaderIntent>(ReaderIntent.ShowFullTranslation("s1")), intents)

        all.clear()
        node.performTouchInput { click(term) }
        rule.waitForIdle()
        assertEquals(listOf<ReaderIntent>(ReaderIntent.OpenTerm("heap")), intents)
    }

    @Test
    fun `浮层经 AiLabel 显示整段全译，贴在段落正下方，版面不移动`() {
        launch()
        val nextBefore = paragraphNode(2).getBoundsInRoot()
        open("s1")
        rule.onNodeWithText("第 1 段的全译。").assertExists()
        rule.onNodeWithText("AI 生成", substring = true).assertExists()
        val popup = rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION).getBoundsInRoot()
        val anchor = paragraphNode(1).getBoundsInRoot()
        assertTrue("浮层在段落下方：$popup / $anchor", popup.top >= anchor.bottom)
        assertEquals("下一段没有被推开", nextBefore, paragraphNode(2).getBoundsInRoot())
    }

    @Test
    fun `离底太近时浮层改到段落上方`() {
        launch()
        rule.runOnIdle { scope.launch { listState.scrollToItem(paragraphs.lastIndex) } }
        rule.waitForIdle()
        open("s7")
        val popup = rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION).getBoundsInRoot()
        val anchor = paragraphNode(7).getBoundsInRoot()
        assertTrue("浮层在段落上方：$popup / $anchor", popup.bottom <= anchor.top)
    }

    @Test
    fun `点收起、点浮层外面、在外面滑动都关闭；点浮层自己不关闭`() {
        launch(open = "s1")
        rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION).performTouchInput { click(Offset(8f, 8f)) }
        rule.waitForIdle()
        assertEquals(emptyList<ReaderIntent>(), intents)

        rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION_CLOSE).performClick()
        assertEquals(ReaderIntent.DismissFullTranslation, intents.last())
        all.clear()
        rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION_OUTSIDE).performTouchInput { click(Offset(10f, 10f)) }
        assertEquals(listOf<ReaderIntent>(ReaderIntent.DismissFullTranslation), intents)
        all.clear()
        rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION_OUTSIDE).performTouchInput { swipeUp() }
        assertEquals(ReaderIntent.DismissFullTranslation, intents.first())
    }

    @Test
    fun `列表滚动（如惯性滚动）也关闭浮层`() {
        launch(open = "s1")
        rule.runOnIdle { scope.launch { listState.animateScrollBy(600f) } }
        rule.waitForIdle()
        assertTrue(intents.contains(ReaderIntent.DismissFullTranslation))
    }

    @Test
    fun `看术语卡：收起浮层并打开段内第一个术语`() {
        launch(open = "s1")
        rule.onNodeWithTag(ReaderTags.FULL_TRANSLATION_TERM).performClick()
        assertEquals(listOf(ReaderIntent.DismissFullTranslation, ReaderIntent.OpenTerm("heap")), intents)
    }

    @Test
    fun `浮层位置：下方放得下贴下方，否则上方，上下都放不下贴容器底边`() {
        data class Case(val top: Int, val bottom: Int, val popup: Int, val container: Int, val expected: Int)
        val cases = listOf(
            Case(top = 100, bottom = 200, popup = 300, container = 1000, expected = 204),
            Case(top = 100, bottom = 200, popup = 796, container = 1000, expected = 204),
            Case(top = 700, bottom = 900, popup = 300, container = 1000, expected = 396),
            Case(top = 304, bottom = 900, popup = 300, container = 1000, expected = 0),
            Case(top = 200, bottom = 900, popup = 300, container = 1000, expected = 700),
            Case(top = 0, bottom = 900, popup = 1200, container = 1000, expected = 0)
        )
        for (c in cases) {
            assertEquals(c.toString(), c.expected, fullTranslationTop(c.top, c.bottom, c.popup, c.container, gap = 4))
        }
    }
}
