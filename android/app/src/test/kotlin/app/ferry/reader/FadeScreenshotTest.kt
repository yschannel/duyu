package app.ferry.reader

import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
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
 * 渐隐模式手动 L0、L1、L3 各一张（同一页内容），手机浅色 / 深色各一套（T-18a 验收标准）。
 * 同一页里有标题和代码段：它们在任何层级下都保持原样。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FadeScreenshotTest {
    private fun ready(text: String, vararg usages: TermUsage) =
        ParagraphTranslation.Ready(text, "deepseek-chat", "translate.v1", suspectCount = 0, termUsage = usages.toList())

    private val heap = TermUsage("t-heap", "binary heap", "二叉堆", true)
    private val key = TermUsage("t-key", "key", "键", true)
    private val root = TermUsage("t-root", "root", "根", true)
    private val sift = TermUsage("t-sift", "sift down", "下沉", false)

    private val page = listOf(
        Triple("6.1 Heaps", SegmentRole.HEADING, ready("6.1 堆")),
        Triple(
            "A binary heap is a complete binary tree in which the key of every node is at most the key of its parent.",
            SegmentRole.BODY,
            ready("二叉堆是一棵完全二叉树，其中每个结点的键都不大于其父结点的键。", heap, key)
        ),
        Triple(
            "The largest key is therefore stored at the root.",
            SegmentRole.BODY,
            ready("因此最大的键存放在根上。", key, root)
        ),
        Triple("while (i > 0 && a[parent(i)] < a[i]) swap(a, i, parent(i))", SegmentRole.CODE, ready("（代码）")),
        Triple(
            "To restore the heap property we sift down the new root until both children are smaller.",
            SegmentRole.BODY,
            ready("为了恢复堆性质，我们让新的根逐层下滤，直到两个孩子都更小。", root, sift)
        )
    )

    private fun state(level: FadeLevel) = ReaderState(
        loading = false,
        title = "Chapter 6 · Heapsort",
        paragraphs = page.mapIndexed { i, (text, role, translation) ->
            ReaderParagraph(
                segmentId = "s$i",
                text = text,
                role = role,
                translation = translation,
                fingerprint = "fp$i",
                unmasteredTerms = 1,
                fadeLevel = level
            )
        },
        mode = ReaderMode.FADE,
        anchorSegmentId = "s0",
        density = Density.Manual(level)
    )

    private fun capture(name: String, dark: Boolean, level: FadeLevel) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) { ReaderScreen(state = state(level), onIntent = {}) }
        }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun l0PhoneLight() = capture("reader_fade_l0_phone_light", dark = false, FadeLevel.L0_FULL)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun l0PhoneDark() = capture("reader_fade_l0_phone_dark", dark = true, FadeLevel.L0_FULL)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun l1PhoneLight() = capture("reader_fade_l1_phone_light", dark = false, FadeLevel.L1_TERMS_KEPT)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun l1PhoneDark() = capture("reader_fade_l1_phone_dark", dark = true, FadeLevel.L1_TERMS_KEPT)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun l3PhoneLight() = capture("reader_fade_l3_phone_light", dark = false, FadeLevel.L3_ORIGINAL)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun l3PhoneDark() = capture("reader_fade_l3_phone_dark", dark = true, FadeLevel.L3_ORIGINAL)

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
    }
}
