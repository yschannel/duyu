package app.ferry.term

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import app.ferry.core.model.Authority
import app.ferry.core.model.SegmentRole
import app.ferry.reader.ParagraphTranslation
import app.ferry.reader.ReaderIntent
import app.ferry.reader.ReaderParagraph
import app.ferry.reader.ReaderScreen
import app.ferry.reader.ReaderState
import app.ferry.reader.TermSpan
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 高亮术语可点；术语卡上点出处、关闭发出对应意图；MODEL 义项经 AiLabel，模型和提示词显示"未记录"。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class TermCardUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val all = mutableListOf<ReaderIntent>()

    /** 视口上报与本测试无关，滤掉。 */
    private val intents get() = all.filterNot { it is ReaderIntent.ViewportChanged }

    private val paragraph = ReaderParagraph(
        "s1",
        "A heap is a tree.",
        SegmentRole.BODY,
        ParagraphTranslation.Pending,
        page = 7,
        terms = listOf(TermSpan("heap", 2, 6))
    )

    private fun launch(card: TermCardState? = null) {
        rule.setContent {
            FerryTheme(darkTheme = false) {
                ReaderScreen(
                    state = ReaderState(loading = false, paragraphs = listOf(paragraph), termCard = card),
                    onIntent = { all += it }
                )
            }
        }
    }

    private fun card(authority: Authority) = TermCardState.Ready(
        TermCard(
            TermSense("heap", "heap", "堆", "满足堆性质的完全二叉树", authority),
            "Chapter 6",
            TermSourceRef("s1", 7, "A heap is a tree.")
        )
    )

    @Test
    fun tappingAHighlightedTermOpensItsCard() {
        launch()
        rule.onNodeWithText("A heap is a tree.").performFirstLinkClick()
        assertEquals(listOf<ReaderIntent>(ReaderIntent.OpenTerm("heap")), intents)
    }

    @Test
    fun sourceAndCloseSendTheirIntents() {
        launch(card(Authority.STANDARD))
        rule.onNodeWithTag(TermCardTags.SOURCE).performClick()
        rule.onNodeWithTag(TermCardTags.CLOSE).performClick()
        assertEquals(listOf(ReaderIntent.JumpToTermSource, ReaderIntent.CloseTermCard), intents)
    }

    @Test
    fun modelSenseGoesThroughAiLabelWithUnrecordedProvenance() {
        launch(card(Authority.MODEL))
        rule.onNodeWithText("AI 生成").assertIsDisplayed()
        rule.onNodeWithText("模型：未记录 · 提示词：未记录").assertIsDisplayed()
    }

    @Test
    fun nonModelSenseHasNoAiLabel() {
        launch(card(Authority.COURSE))
        rule.onNodeWithText("AI 生成").assertDoesNotExist()
        rule.onNodeWithText("课程").assertIsDisplayed()
    }
}
