package app.ferry.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermUsage
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 渐隐模式的显示（t-18-fade-ui.md 第 3 节）：L0 只有译文，L1 术语换回原文、可点，L3 只有原文。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FadeUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val intents = mutableListOf<ReaderIntent>()

    private val original = "A binary heap is a complete tree."
    private val ready = ParagraphTranslation.Ready(
        text = "二叉堆是一棵完全树。",
        modelId = "model-x",
        promptVersion = "translate.v1",
        suspectCount = 0,
        termUsage = listOf(TermUsage("t1", "binary heap", "二叉堆", true))
    )

    private fun paragraph(
        level: FadeLevel?,
        translation: ParagraphTranslation = ready,
        role: SegmentRole = SegmentRole.BODY,
        text: String = original,
        terms: List<TermSpan> = listOf(TermSpan("t1", 2, 13, gloss = "二叉堆"))
    ) = ReaderParagraph(
        segmentId = "s0",
        text = text,
        role = role,
        translation = translation,
        fingerprint = "fp",
        terms = terms,
        unmasteredTerms = 1,
        fadeLevel = level
    )

    private var shown by mutableStateOf<ReaderParagraph?>(null)

    private fun launch(paragraph: ReaderParagraph, mode: ReaderMode = ReaderMode.FADE) {
        shown = paragraph
        rule.setContent {
            FerryTheme(darkTheme = false) {
                ReaderScreen(
                    state = ReaderState(loading = false, paragraphs = listOfNotNull(shown), mode = mode),
                    onIntent = { intents += it }
                )
            }
        }
        rule.waitForIdle()
    }

    /** 点显示文字里第 [offset] 个字符所在的位置（术语链接没有单独的文字节点，按排版结果找坐标）。 */
    private fun SemanticsNodeInteraction.clickCharAt(offset: Int) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val box = layouts.single().getBoundingBox(offset)
        performTouchInput { click(box.center) }
        rule.waitForIdle()
    }

    private fun assertShown(text: String) = rule.onNodeWithText(text, substring = true).assertExists()

    private fun assertNotShown(text: String) = rule.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test
    fun `模式切换有原文、对照、渐隐三项，点渐隐发出切换`() {
        launch(paragraph(FadeLevel.L0_FULL), mode = ReaderMode.ORIGINAL)
        rule.onNodeWithTag(ReaderTags.MODE_FADE).performClick()
        assertEquals(ReaderIntent.SetMode(ReaderMode.FADE), intents.last())
    }

    @Test
    fun `渐隐项在渐隐模式下是选中状态`() {
        launch(paragraph(FadeLevel.L0_FULL))
        rule.onNodeWithTag(ReaderTags.MODE_FADE).assertIsSelected()
    }

    @Test
    fun `L0 只显示译文，经 AiLabel，不显示原文`() {
        launch(paragraph(FadeLevel.L0_FULL))
        assertShown("二叉堆是一棵完全树。")
        assertShown("AI 生成")
        assertNotShown(original)
    }

    @Test
    fun `L1 译文里的约定译名换回原文，点它弹术语卡`() {
        launch(paragraph(FadeLevel.L1_TERMS_KEPT))
        assertShown("binary heap是一棵完全树。")
        assertShown("AI 生成")
        assertNotShown(original)
        rule.onNodeWithTag(ReaderTags.FADE_KEPT_TRANSLATION, useUnmergedTree = true).clickCharAt(0)
        assertEquals(ReaderIntent.OpenTerm("t1"), intents.last())
    }

    @Test
    fun `L3 只显示原文，没有译文和 AI 标识`() {
        launch(paragraph(FadeLevel.L3_ORIGINAL))
        assertShown(original)
        assertNotShown("二叉堆")
        assertNotShown("AI 生成")
    }

    /** 第 3 节"无任何标记"：有绑定的 L3 段落没有链接，点术语所在位置什么也不发。 */
    @Test
    fun `L3 有绑定也不带术语标记、点了不弹卡`() {
        launch(paragraph(FadeLevel.L3_ORIGINAL))
        val node = rule.onNodeWithTag(ReaderTags.FADE_PLAIN_ORIGINAL, useUnmergedTree = true)
        assertEquals(0, node.linkCount())
        node.clickCharAt(4)
        assertEquals(emptyList<ReaderIntent>(), intents.filterIsInstance<ReaderIntent.OpenTerm>())
    }

    @Test
    fun `L2 显示原文，未掌握的术语可点开术语卡，读屏读得到注释`() {
        val mastered = TermSpan("t2", 28, 32)
        launch(paragraph(FadeLevel.L2_GLOSSED, terms = listOf(TermSpan("t1", 2, 13, gloss = "二叉堆"), mastered)))
        assertNotShown("二叉堆是一棵完全树")
        assertNotShown("AI 生成")
        val node = rule.onNodeWithTag(ReaderTags.FADE_GLOSSED_ORIGINAL, useUnmergedTree = true)
        node.assertTextEquals(original)
        node.assert(hasContentDescription("A binary heap（二叉堆） is a complete tree."))
        assertEquals("已掌握的术语不标", 1, node.linkCount())
        node.clickCharAt(4)
        assertEquals(ReaderIntent.OpenTerm("t1"), intents.last())
    }

    @Test
    fun `L2 同段多个术语、术语跨行：每个都可点，注释都读得到`() {
        val words = List(40) { "word$it" }.joinToString(" ")
        val text = "$words binary heap spanning several more words here and $words key end."
        val heapStart = text.indexOf("binary heap")
        val longEnd = text.indexOf(" and ")
        val keyStart = text.lastIndexOf("key")
        val terms = listOf(
            TermSpan("t1", heapStart, longEnd, gloss = "很长的术语"),
            TermSpan("t2", keyStart, keyStart + 3, gloss = "键")
        )
        launch(paragraph(FadeLevel.L2_GLOSSED, text = text, terms = terms))
        val node = rule.onNodeWithTag(ReaderTags.FADE_GLOSSED_ORIGINAL, useUnmergedTree = true)
        val layout = node.textLayout()
        assertTrue("测试数据：长术语要跨行", layout.getLineForOffset(heapStart) < layout.getLineForOffset(longEnd - 1))
        assertEquals(2, node.linkCount())
        node.assert(hasContentDescription("several more words here（很长的术语）", substring = true))
        node.assert(hasContentDescription("key（键） end.", substring = true))
        node.clickCharAt(keyStart + 1)
        assertEquals(ReaderIntent.OpenTerm("t2"), intents.last())
    }

    @Test
    fun `L2 的行高约为 2_15 倍，给注释留出位置`() {
        launch(paragraph(FadeLevel.L2_GLOSSED))
        val glossed = rule.onNodeWithTag(ReaderTags.FADE_GLOSSED_ORIGINAL, useUnmergedTree = true).textLayout()
        val fontPx = with(glossed.layoutInput.density) { glossed.layoutInput.style.fontSize.toPx() }
        val ratio = (glossed.getLineBottom(0) - glossed.getLineTop(0)) / fontPx
        assertTrue("行高 / 字号 = $ratio", ratio in 2.0f..2.3f)
    }

    @Test
    fun `标题、代码、公式段在 L2 下不加注`() {
        launch(paragraph(FadeLevel.L2_GLOSSED, role = SegmentRole.HEADING))
        rule.onNodeWithTag(ReaderTags.FADE_GLOSSED_ORIGINAL, useUnmergedTree = true).assertDoesNotExist()
        for (role in listOf(SegmentRole.CODE, SegmentRole.FORMULA)) {
            shown = paragraph(FadeLevel.L2_GLOSSED, role = role)
            rule.waitForIdle()
            rule.onNodeWithTag(ReaderTags.FADE_GLOSSED_ORIGINAL, useUnmergedTree = true).assertDoesNotExist()
            assertShown(original)
        }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    private fun SemanticsNodeInteraction.linkCount(): Int {
        val text = fetchSemanticsNode().config[SemanticsProperties.Text].single()
        return text.getLinkAnnotations(0, text.length).size
    }

    @Test
    fun `L0 还没有当前指纹下的译文：按对照模式显示原文和提示`() {
        launch(paragraph(FadeLevel.L0_FULL, ParagraphTranslation.Waiting))
        assertShown(original)
        assertShown("正在翻译…")
    }

    @Test
    fun `L1 暂时无法翻译：显示原文和重试`() {
        launch(paragraph(FadeLevel.L1_TERMS_KEPT, ParagraphTranslation.Unavailable))
        assertShown(original)
        rule.onNodeWithTag(ReaderTags.TRANSLATION_RETRY).performClick()
        assertEquals(ReaderIntent.RetryTranslation, intents.last())
    }

    @Test
    fun `还没抽取、算不出层级的段落显示原文和正在分析术语`() {
        launch(paragraph(null, ParagraphTranslation.Analyzing))
        assertShown(original)
        assertShown("正在分析术语")
    }

    /** 第 3 节：标题、代码、公式保持原样，L0（含将来的 Tired）也显示原文，不做 L1 替换。 */
    @Test
    fun `标题、代码、公式段在 L0 和 L1 下都显示原文`() {
        launch(paragraph(FadeLevel.L0_FULL))
        for (role in listOf(SegmentRole.HEADING, SegmentRole.CODE, SegmentRole.FORMULA)) {
            for (level in listOf(FadeLevel.L0_FULL, FadeLevel.L1_TERMS_KEPT)) {
                shown = paragraph(level, role = role)
                rule.waitForIdle()
                assertShown(original)
                assertNotShown("二叉堆")
            }
        }
    }
}
