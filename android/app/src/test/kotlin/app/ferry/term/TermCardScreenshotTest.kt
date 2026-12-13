package app.ferry.term

import app.ferry.core.model.Authority
import app.ferry.core.model.SegmentRole
import app.ferry.reader.ParagraphTranslation
import app.ferry.reader.ReaderParagraph
import app.ferry.reader.ReaderScreen
import app.ferry.reader.ReaderState
import app.ferry.reader.TermSpan
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 阅读页上弹出的术语卡（MODEL 义项，经 AiLabel）：手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TermCardScreenshotTest {
    private val text = "A binary heap is a complete binary tree that satisfies the heap property: " +
        "the key of every node is at least the key of its parent."

    private val state = ReaderState(
        loading = false,
        title = "Chapter 6 · Heapsort",
        paragraphs = List(4) { i ->
            ReaderParagraph(
                "s$i",
                text,
                SegmentRole.BODY,
                ParagraphTranslation.Pending,
                page = 7 + i,
                terms = listOf(TermSpan("heap", 9, 13), TermSpan("tree", 35, 39))
            )
        },
        anchorSegmentId = "s0",
        termCard = TermCardState.Ready(
            TermCard(
                TermSense("heap", "binary heap", "二叉堆", "满足堆性质的完全二叉树，常用来实现优先队列。", Authority.MODEL),
                "Chapter 6 · Heapsort",
                TermSourceRef("s0", 7, "A binary heap is a complete binary tree that satisfies the heap property.")
            )
        )
    )

    private fun capture(name: String, dark: Boolean) = captureRoboImage("src/test/screenshots/$name.png") {
        FerryTheme(darkTheme = dark) { ReaderScreen(state = state, onIntent = {}) }
    }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun termCardPhoneLight() = capture("term_card_phone_light", dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun termCardPhoneDark() = capture("term_card_phone_dark", dark = true)

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
    }
}
