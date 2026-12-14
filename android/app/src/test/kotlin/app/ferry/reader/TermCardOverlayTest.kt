package app.ferry.reader

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import app.ferry.core.model.Authority
import app.ferry.core.model.SegmentRole
import app.ferry.term.TermCard
import app.ferry.term.TermCardState
import app.ferry.term.TermCardTags
import app.ferry.term.TermSense
import app.ferry.term.TermSourceRef
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * T-16b 转入的术语卡界面用例：点遮罩关闭；点卡片空白处不关闭、也不穿透到下面的段落；返回键只关卡；
 * 内容很长（长原句、长释义）时卡片不超出屏幕，可以滚到"关闭"。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class TermCardOverlayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val all = mutableListOf<ReaderIntent>()
    private val intents get() = all.filterNot { it is ReaderIntent.ViewportChanged || it is ReaderIntent.ScrollHandled }

    private val paragraphs = List(12) { i ->
        ReaderParagraph(
            "s$i",
            "A heap is a tree whose every node is at most its parent ($i).",
            SegmentRole.BODY,
            ParagraphTranslation.Pending,
            page = 7,
            terms = listOf(TermSpan("heap", 2, 6))
        )
    }

    private fun card(definition: String, sentence: String) = TermCardState.Ready(
        TermCard(
            TermSense("heap", "heap", "堆", definition, Authority.STANDARD),
            "Chapter 6",
            TermSourceRef("s0", 7, sentence)
        )
    )

    private fun launch(card: TermCardState) {
        rule.setContent {
            FerryTheme(darkTheme = false) {
                ReaderScreen(
                    state = ReaderState(loading = false, paragraphs = paragraphs, termCard = card),
                    onIntent = { all += it }
                )
            }
        }
        rule.waitForIdle()
    }

    private val short = card("满足堆性质的完全二叉树", "A heap is a tree.")

    @Test
    fun `点遮罩关卡`() {
        launch(short)
        rule.onRoot().performTouchInput { click(Offset(centerX, 40f)) }
        assertEquals(listOf<ReaderIntent>(ReaderIntent.CloseTermCard), intents)
    }

    @Test
    fun `点卡片空白处不关卡，也不穿透到下面段落里的术语`() {
        launch(short)
        val card = rule.onNodeWithTag(TermCardTags.CARD)
        card.performTouchInput { click(Offset(width - 6f, 6f)) }
        card.performTouchInput { click(Offset(6f, height / 2f)) }
        assertEquals(emptyList<ReaderIntent>(), intents)
    }

    @Test
    fun `返回键只关卡，不退出页面`() {
        launch(short)
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(listOf<ReaderIntent>(ReaderIntent.CloseTermCard), intents)
        assertFalse(rule.activity.isFinishing)
    }

    @Test
    fun `内容很长时卡片不超出屏幕，可以滚到关闭`() {
        val longDefinition = List(40) { "满足堆性质的完全二叉树，常用来实现优先队列（第 $it 句）。" }.joinToString("")
        val longSentence = List(30) {
            "A heap is a complete binary tree whose keys respect the heap order"
        }.joinToString(", ")
        launch(card(longDefinition, longSentence))
        val screen = rule.onRoot().getBoundsInRoot()
        val cardBounds = rule.onNodeWithTag(TermCardTags.CARD).getBoundsInRoot()
        assertTrue("卡片 $cardBounds 不超过屏幕 $screen", cardBounds.top >= screen.top)
        rule.onNodeWithTag(TermCardTags.CLOSE).performScrollTo().assertIsDisplayed()
    }
}
