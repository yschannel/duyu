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
 * 渐隐模式手动 L0、L1、L2、L3 各一张（同一页内容，原文带已绑定术语：L3 不带任何标记），外加自动档混排一张
 * （含右侧层级条和顶部计数），手机浅色 / 深色各一套（T-18a、T-18b 验收标准）。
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

    /** 原文里的已绑定术语：未掌握的带本课译名（L2 注在词上方），root 算已掌握、不注。 */
    private val glosses = mapOf("binary heap" to "二叉堆", "key" to "键", "sift down" to "下滤", "root" to null)

    private fun termsIn(text: String): List<TermSpan> = glosses.flatMap { (term, gloss) ->
        Regex("\\b${Regex.escape(term)}\\b").findAll(text)
            .map { TermSpan("t-$term", it.range.first, it.range.last + 1, gloss) }
            .toList()
    }

    private fun paragraphs(level: FadeLevel?) = page.mapIndexed { i, (text, role, translation) ->
        ReaderParagraph(
            segmentId = "s$i",
            text = text,
            role = role,
            translation = translation,
            fingerprint = "fp$i",
            terms = termsIn(text),
            unmasteredTerms = 1,
            fadeLevel = level
        )
    }

    private fun state(level: FadeLevel) = ReaderState(
        loading = false,
        title = "Chapter 6 · Heapsort",
        paragraphs = paragraphs(level),
        mode = ReaderMode.FADE,
        anchorSegmentId = "s0",
        density = Density.Manual(level)
    )

    private fun capture(name: String, dark: Boolean, state: ReaderState) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) { ReaderScreen(state = state, onIntent = {}) }
        }

    private fun capture(name: String, dark: Boolean, level: FadeLevel) = capture(name, dark, state(level))

    /**
     * 自动档混排：层级由 FadeLevels 调 decideFadeLevel 算出。本课阅读次数在测试里注入 3（T-18d 之前生产代码固定 0，
     * 自动档最多 L1，混排出不来；本人 2026-12-14 决定）。每段的未掌握术语数和句子复杂度不同，覆盖 L0–L3、
     * 定义段封顶 L1、标题 / 代码不参与、未抽取（层级条斜纹）。
     */
    private fun autoMixed(): ReaderState {
        val complex = "Although the heap, which we built in the previous section because sorting needs it, " +
            "is a tree whose nodes satisfy an order that holds whenever a key moves, since it is complete; " +
            "we still check whether each parent that we visit, while we sift down, is larger."
        val rows = listOf(
            Triple("6.2 Maintaining the heap property", SegmentRole.HEADING, 0),
            Triple("A binary heap stores its keys in an array.", SegmentRole.BODY, 0),
            Triple("To insert a key, we put it at the end and sift down from the root.", SegmentRole.BODY, 2),
            Triple(complex, SegmentRole.BODY, 5),
            Triple("Each swap takes constant time, so insertion is fast.", SegmentRole.BODY, 4),
            Triple("A heap is a complete binary tree with the heap property.", SegmentRole.DEFINITION, 0),
            Triple("while (i > 0) swap(a, i, parent(i))", SegmentRole.CODE, 0)
        )
        val translations = listOf(
            "6.2 维护堆性质",
            "二叉堆把键存放在数组里。",
            "插入一个键时，把它放到末尾，再从根下滤。",
            "虽然我们在上一节为排序建好的堆是一棵结点满足某种次序的树，但每访问一个父结点，仍要检查它是否更大。",
            "每次交换只要常数时间，所以插入很快。",
            "堆是具有堆性质的完全二叉树。",
            "（代码）"
        )
        val extracted = rows.mapIndexed { i, (text, role, unmastered) ->
            ReaderParagraph(
                segmentId = "a$i",
                text = text,
                role = role,
                translation = ready(translations[i]),
                fingerprint = "fa$i",
                terms = termsIn(text),
                unmasteredTerms = unmastered
            )
        }
        val pending = List(6) { i ->
            ReaderParagraph(
                "p$i",
                "Paragraph ${i + 1} of the next section.",
                SegmentRole.BODY,
                ParagraphTranslation.Analyzing
            )
        }
        val leveled = FadeLevels(sessionsRead = 3).apply(extracted + pending, Density.Auto)
        return ReaderState(
            loading = false,
            title = "Chapter 6 · Heapsort",
            paragraphs = leveled,
            mode = ReaderMode.FADE,
            anchorSegmentId = "a0"
        )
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
    fun l2PhoneLight() = capture("reader_fade_l2_phone_light", dark = false, FadeLevel.L2_GLOSSED)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun l2PhoneDark() = capture("reader_fade_l2_phone_dark", dark = true, FadeLevel.L2_GLOSSED)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun autoMixedPhoneLight() = capture("reader_fade_auto_mixed_phone_light", dark = false, autoMixed())

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun autoMixedPhoneDark() = capture("reader_fade_auto_mixed_phone_dark", dark = true, autoMixed())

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
