package app.ferry.reader

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermUsage
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 对照模式下的翻译状态截图（T-15b）：译文到达后（带术语使用声明、无法翻译、暂时无法翻译）和等待中（带等待提示）；
 * 手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。页面上没有无限动画，可以直接截图。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TranslationScreenshotTest {
    private fun paragraph(i: Int, translation: ParagraphTranslation) = ReaderParagraph(
        segmentId = "s$i",
        text = TEXTS[i % TEXTS.size],
        role = SegmentRole.BODY,
        translation = translation,
        fingerprint = "fp$i"
    )

    private val arrived = listOf(
        paragraph(
            0,
            ParagraphTranslation.Ready(
                text = "二叉堆是一棵满足堆序性质的完全二叉树。",
                modelId = "deepseek-flash",
                promptVersion = "translate.v1",
                suspectCount = 0,
                termUsage = listOf(
                    TermUsage("t1", "binary heap", "二叉堆", matched = true),
                    TermUsage("t2", "complete binary tree", "完全二叉树", matched = true)
                )
            )
        ),
        paragraph(
            1,
            ParagraphTranslation.Ready(
                text = "每个结点的键不大于其子结点的键。",
                modelId = "deepseek-flash",
                promptVersion = "translate.v1",
                suspectCount = 1,
                termUsage = listOf(TermUsage("t3", "key", "关键字", matched = false))
            )
        ),
        paragraph(2, ParagraphTranslation.Blocked),
        paragraph(3, ParagraphTranslation.Unavailable)
    )

    private val waiting = listOf(
        paragraph(0, ParagraphTranslation.Waiting),
        paragraph(1, ParagraphTranslation.Waiting),
        paragraph(2, ParagraphTranslation.Waiting)
    )

    private fun capture(name: String, dark: Boolean, paragraphs: List<ReaderParagraph>, slow: Boolean) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) {
                ReaderScreen(
                    state = ReaderState(
                        loading = false,
                        title = "Chapter 6 · Heapsort",
                        paragraphs = paragraphs,
                        mode = ReaderMode.BILINGUAL,
                        anchorSegmentId = "s0",
                        translationSlow = slow
                    ),
                    onIntent = {}
                )
            }
        }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun arrivedPhoneLight() = capture("reader_translation_arrived_phone_light", false, arrived, slow = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun arrivedPhoneDark() = capture("reader_translation_arrived_phone_dark", true, arrived, slow = false)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun waitingPhoneLight() = capture("reader_translation_waiting_phone_light", false, waiting, slow = true)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun waitingPhoneDark() = capture("reader_translation_waiting_phone_dark", true, waiting, slow = true)

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
        val TEXTS = listOf(
            "A binary heap is a complete binary tree that satisfies the heap order.",
            "The key of every node is at most the keys of its children.",
            "This paragraph was rejected by the translation service.",
            "The translation service is temporarily unavailable for this paragraph."
        )
    }
}
