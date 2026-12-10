package app.ferry.reader

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.ferry.core.model.SegmentRole
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 界面把视口内的全部段落报给 ViewModel；"重试"和"取消"发出对应的意图。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class TranslationUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val intents = mutableListOf<ReaderIntent>()

    private fun launch(paragraphs: List<ReaderParagraph>, slow: Boolean = false, analysis: AnalysisStatus? = null) {
        rule.setContent {
            FerryTheme(darkTheme = false) {
                ReaderScreen(
                    state = ReaderState(
                        loading = false,
                        paragraphs = paragraphs,
                        mode = ReaderMode.BILINGUAL,
                        translationSlow = slow,
                        analysis = analysis
                    ),
                    onIntent = { intents += it }
                )
            }
        }
        rule.waitForIdle()
    }

    private fun pending(count: Int) = List(count) { i ->
        ReaderParagraph("s$i", "Paragraph $i", SegmentRole.BODY, ParagraphTranslation.Pending, "fp$i")
    }

    @Test
    fun `上报的视口包含屏幕上的全部段落，滚动后跟着变`() {
        launch(pending(200))
        val first = intents.filterIsInstance<ReaderIntent.ViewportChanged>().last()
        assertEquals("s0", first.topSegmentId)
        assertTrue("一屏应能放下多段短段落：${first.visibleSegmentIds}", first.visibleSegmentIds.size > 3)
        assertEquals(first.visibleSegmentIds.indices.map { "s$it" }, first.visibleSegmentIds)

        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(100)
        rule.waitForIdle()

        val scrolled = intents.filterIsInstance<ReaderIntent.ViewportChanged>().last()
        assertEquals("s100", scrolled.topSegmentId)
        // 视口内是连续的一段，包含顶部那段；上一段可能落在顶部 contentPadding 里，所以从 99 起也算对
        val indices = scrolled.visibleSegmentIds.map { it.drop(1).toInt() }
        assertTrue("$indices", 100 in indices && indices.first() >= 99)
        assertEquals((indices.first()..indices.last()).toList(), indices)
    }

    @Test
    fun `暂时无法翻译的段落点重试发出 RetryTranslation`() {
        launch(listOf(ReaderParagraph("s0", "Paragraph", SegmentRole.BODY, ParagraphTranslation.Unavailable, "fp")))
        rule.onNodeWithTag(ReaderTags.TRANSLATION_RETRY).performClick()
        assertTrue(ReaderIntent.RetryTranslation in intents)
    }

    @Test
    fun `等待提示里点取消发出 CancelTranslation`() {
        launch(pending(3), slow = true)
        rule.onNodeWithTag(ReaderTags.TRANSLATION_CANCEL).performClick()
        assertTrue(ReaderIntent.CancelTranslation in intents)
    }

    @Test
    fun `术语分析较慢时点取消发出 CancelAnalysis`() {
        launch(pending(3), analysis = AnalysisStatus.Running(1, 3, slow = true))
        rule.onNodeWithTag(ReaderTags.ANALYSIS_CANCEL).performClick()
        assertTrue(ReaderIntent.CancelAnalysis in intents)
    }

    @Test
    fun `术语分析取消后点重试发出 RetryAnalysis`() {
        launch(pending(3), analysis = AnalysisStatus.Cancelled)
        rule.onNodeWithTag(ReaderTags.ANALYSIS_RETRY).performClick()
        assertTrue(ReaderIntent.RetryAnalysis in intents)
    }
}
