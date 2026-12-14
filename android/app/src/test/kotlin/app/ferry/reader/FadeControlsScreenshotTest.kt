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
 * T-18c 截图：滑杆各档（自动 / L0–L3，同一页内容）、"累了"横幅、长按全译浮层，手机浅色 / 深色各一套；
 * 另加窄屏 + 大字号 + 密集长译名的 L2（注释截断加…、挤不下的不画）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FadeControlsScreenshotTest {
    private fun ready(text: String, vararg usages: TermUsage) =
        ParagraphTranslation.Ready(text, "deepseek-chat", "translate.v1", suspectCount = 0, termUsage = usages.toList())

    private val heap = TermUsage("t-heap", "binary heap", "二叉堆", true)
    private val key = TermUsage("t-key", "key", "键", true)

    private val page = listOf(
        Triple("6.2 Binary Heaps", SegmentRole.HEADING, ready("6.2 二叉堆")),
        Triple(
            "A binary heap is a complete binary tree in which the key of every node " +
                "is at most the key of its children.",
            SegmentRole.DEFINITION,
            ready("二叉堆是一棵完全二叉树，其中每个结点的键都不大于其子结点的键。", heap, key)
        ),
        Triple(
            "Because the tree is complete, it fits in an array: the children of index i sit at 2i + 1 and 2i + 2.",
            SegmentRole.BODY,
            ready("因为这棵树是完全的，它可以放进数组：下标 i 的子结点在 2i + 1 和 2i + 2。")
        ),
        Triple(
            "To insert a key, we put it at the end of the array and let it sift up until heap order is restored.",
            SegmentRole.BODY,
            ready("插入一个键时，先把它放到数组末尾，再让它上滤，直到恢复堆序。", key)
        ),
        Triple(
            "Each swap takes constant time and the tree has logarithmic height, so insertion runs in O(log n) time.",
            SegmentRole.BODY,
            ready("每次交换只要常数时间，而树高是对数级的，所以插入的运行时间是 O(log n)。")
        )
    )

    private val glosses = mapOf("binary heap" to "二叉堆", "key" to "键", "sift up" to "上滤", "heap order" to "堆序")

    private fun termsIn(text: String): List<TermSpan> = glosses.flatMap { (term, gloss) ->
        Regex("\\b${Regex.escape(term)}\\b").findAll(text)
            .map { TermSpan("t-$term", it.range.first, it.range.last + 1, gloss) }
            .toList()
    }.sortedBy { it.start }

    private fun base() = page.mapIndexed { i, (text, role, translation) ->
        val terms = termsIn(text)
        ReaderParagraph(
            segmentId = "s$i",
            text = text,
            role = role,
            translation = translation,
            fingerprint = "fp$i",
            terms = terms,
            unmasteredTerms = terms.map { it.termId }.distinct().size
        )
    }

    /** 层级照常由 decideFadeLevel 算（经 FadeLevels）；阅读次数给 0，自动档是冷启动，滑杆下面有提示。 */
    private fun state(density: Density, before: Density? = null, open: String? = null) = ReaderState(
        loading = false,
        title = "第 6 章　堆与优先队列",
        paragraphs = FadeLevels().apply(base(), density),
        mode = ReaderMode.FADE,
        anchorSegmentId = "s0",
        density = density,
        densityBeforeTired = before,
        coldStart = true,
        fullTranslationId = open
    )

    private fun capture(name: String, dark: Boolean, state: ReaderState) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) { ReaderScreen(state = state, onIntent = {}) }
        }

    private fun slider(step: String, density: Density, dark: Boolean) =
        capture("reader_density_${step}_phone_${if (dark) "dark" else "light"}", dark, state(density))

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun sliderAutoLight() = slider("auto", Density.Auto, dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun sliderAutoDark() = slider("auto", Density.Auto, dark = true)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun sliderL0Light() = slider("l0", Density.Manual(FadeLevel.L0_FULL), dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun sliderL0Dark() = slider("l0", Density.Manual(FadeLevel.L0_FULL), dark = true)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun sliderL1Light() = slider("l1", Density.Manual(FadeLevel.L1_TERMS_KEPT), dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun sliderL1Dark() = slider("l1", Density.Manual(FadeLevel.L1_TERMS_KEPT), dark = true)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun sliderL2Light() = slider("l2", Density.Manual(FadeLevel.L2_GLOSSED), dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun sliderL2Dark() = slider("l2", Density.Manual(FadeLevel.L2_GLOSSED), dark = true)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun sliderL3Light() = slider("l3", Density.Manual(FadeLevel.L3_ORIGINAL), dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun sliderL3Dark() = slider("l3", Density.Manual(FadeLevel.L3_ORIGINAL), dark = true)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun tiredLight() =
        capture("reader_tired_phone_light", false, state(Density.Tired, Density.Manual(FadeLevel.L2_GLOSSED)))

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun tiredDark() =
        capture("reader_tired_phone_dark", true, state(Density.Tired, Density.Manual(FadeLevel.L2_GLOSSED)))

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun fullTranslationLight() =
        capture("reader_full_translation_phone_light", false, state(Density.Manual(FadeLevel.L3_ORIGINAL), open = "s3"))

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun fullTranslationDark() =
        capture("reader_full_translation_phone_dark", true, state(Density.Manual(FadeLevel.L3_ORIGINAL), open = "s3"))

    /** 窄屏 + 2 倍字号 + 一行里多个长译名：长的截断加…，实在挤不下的不画（下划线还在）。 */
    private fun dense(): ReaderState {
        val text = "The binary heap order key sift up rule keeps every key above its children in the heap order."
        val long = mapOf(
            "binary heap" to "二叉堆（用数组存放的完全二叉树）",
            "heap order" to "堆序性质",
            "key" to "关键字（键值）",
            "sift up" to "上滤操作（向上调整）"
        )
        val terms = long.flatMap { (term, gloss) ->
            Regex("\\b${Regex.escape(term)}\\b").findAll(text)
                .map { TermSpan("t-$term", it.range.first, it.range.last + 1, gloss) }.toList()
        }.sortedBy { it.start }.fold(mutableListOf<TermSpan>()) { acc, s ->
            if (acc.isEmpty() || s.start >= acc.last().end) acc += s
            acc
        }
        val p = ReaderParagraph(
            "d0",
            text,
            SegmentRole.BODY,
            ParagraphTranslation.Pending,
            "fp",
            terms = terms,
            unmasteredTerms = terms.size,
            fadeLevel = FadeLevel.L2_GLOSSED
        )
        return ReaderState(
            loading = false,
            title = "Chapter 6",
            paragraphs = listOf(p),
            mode = ReaderMode.FADE,
            density = Density.Manual(FadeLevel.L2_GLOSSED)
        )
    }

    @Test
    @Config(qualifiers = NARROW_LARGE_LIGHT, fontScale = 2f)
    fun glossDenseNarrowLight() = capture("reader_fade_l2_dense_narrow_light", false, dense())

    @Test
    @Config(qualifiers = NARROW_LARGE_DARK, fontScale = 2f)
    fun glossDenseNarrowDark() = capture("reader_fade_l2_dense_narrow_dark", true, dense())

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
        const val NARROW_LARGE_LIGHT = "w320dp-h640dp-port-notnight-xhdpi"
        const val NARROW_LARGE_DARK = "w320dp-h640dp-port-night-xhdpi"
    }
}
