package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeInput
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.domain.fade.decideFadeLevel
import app.ferry.core.domain.fade.syntaxComplexity
import app.ferry.core.model.SegmentRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 渐隐模式的三个输入（t-18-fade-ui.md 第 7 节第 6 条）：层级只来自 decideFadeLevel；
 * 未掌握术语数来自 ReaderSource，复杂度 = syntaxComplexity(原文)，本课阅读次数在 T-18d 前固定为 0。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderFadeTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val simple = "A heap is a tree."
    private val complex = "Although the heap, which we built in the previous section because sorting needs it, " +
        "is a tree whose nodes satisfy an order that holds whenever a key moves, since it is complete; " +
        "we still check whether each parent that we visit, while we sift down, is larger."

    private fun paragraph(id: String, text: String, unmastered: Int?, role: SegmentRole = SegmentRole.BODY) =
        ReaderParagraph(
            segmentId = id,
            text = text,
            role = role,
            translation = if (unmastered == null) ParagraphTranslation.Analyzing else ParagraphTranslation.Pending,
            fingerprint = unmastered?.let { "fp-$id" },
            unmasteredTerms = unmastered
        )

    private val paragraphs = listOf(
        paragraph("plain", simple, 0),
        paragraph("many", complex, 5),
        paragraph("few", complex, 1),
        paragraph("def", simple, 0, SegmentRole.DEFINITION),
        paragraph("code", "for (i in 0 until n) swap(a, i)", 0, SegmentRole.CODE),
        paragraph("pending", simple, null)
    )

    private fun viewModel(source: List<ReaderParagraph> = paragraphs, translation: DocumentTranslation? = null) =
        ReaderViewModel(
            SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
            FakeReaderSource(source),
            translation = translation ?: DocumentTranslation { _, _ -> emptyFlow() }
        )

    private fun levels(vm: ReaderViewModel) = vm.state.value.paragraphs.associate { it.segmentId to it.fadeLevel }

    @Test
    fun `每段层级等于用同样三个输入调用 decideFadeLevel 的结果`() {
        val densities = listOf(Density.Auto, Density.Tired) + FadeLevel.entries.map { Density.Manual(it) }
        for (density in densities) {
            val vm = viewModel()
            vm.onIntent(ReaderIntent.SetDensity(density))
            for (p in vm.state.value.paragraphs.filter { it.unmasteredTerms != null }) {
                val expected = decideFadeLevel(
                    FadeInput(p.role, p.unmasteredTerms!!, syntaxComplexity(p.text), density, sessionsReadInCourse = 0)
                )
                assertEquals("$density / ${p.segmentId}", expected, p.fadeLevel)
            }
        }
    }

    @Test
    fun `自动档在 T-18d 之前一直冷启动：简单且全掌握的段落也最多 L1`() {
        assertTrue("测试数据：complex 应算复杂", syntaxComplexity(complex) >= 0.5f)
        assertTrue("测试数据：simple 不应算复杂", syntaxComplexity(simple) < 0.5f)
        val levels = levels(viewModel())
        assertEquals(FadeLevel.L1_TERMS_KEPT, levels["plain"])
        assertEquals(FadeLevel.L0_FULL, levels["many"])
        assertEquals(FadeLevel.L1_TERMS_KEPT, levels["few"])
        assertEquals(FadeLevel.L1_TERMS_KEPT, levels["def"])
    }

    /** 截图测试要的自动档混排：阅读次数只能在测试里经 FadeLevels 注入，生产代码仍固定为 0（T-18d 之前）。 */
    @Test
    fun `注入阅读次数 3 后自动档才会出现 L2 和 L3`() {
        val warm = FadeLevels(sessionsRead = 3).apply(paragraphs, Density.Auto)
            .associate { it.segmentId to it.fadeLevel }
        assertEquals(FadeLevel.L3_ORIGINAL, warm["plain"])
        assertEquals(FadeLevel.L0_FULL, warm["many"])
        assertEquals(FadeLevel.L2_GLOSSED, warm["few"])
        assertEquals("定义段在自动档最多 L1", FadeLevel.L1_TERMS_KEPT, warm["def"])
        val cold = FadeLevels().apply(paragraphs, Density.Auto).associate { it.segmentId to it.fadeLevel }
        assertEquals(FadeLevel.L1_TERMS_KEPT, cold["plain"])
    }

    @Test
    fun `默认密度是自动`() {
        assertEquals(Density.Auto, viewModel().state.value.density)
    }

    @Test
    fun `手动档所有能算出层级的段落都用该档，包括定义段`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        val levels = levels(vm)
        assertEquals(setOf(FadeLevel.L3_ORIGINAL), levels.filterKeys { it != "pending" }.values.toSet())
    }

    @Test
    fun `还没抽取术语的段落算不出层级`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L0_FULL)))
        assertNull(levels(vm)["pending"])
    }

    /** 渐隐模式下只为要显示译文的段落（L0、L1 的正文段）请求翻译；L3 不花额度，标题、代码、公式也不请求。 */
    @Test
    fun `渐隐模式只为 L0 和 L1 的正文段请求翻译`() {
        val requested = mutableListOf<String>()
        val vm = viewModel(translation = { _, ids ->
            requested += ids
            emptyFlow()
        })
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        vm.onIntent(ReaderIntent.ViewportChanged("plain", paragraphs.map { it.segmentId }))
        assertEquals(emptyList<String>(), requested)

        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L1_TERMS_KEPT)))
        assertEquals(listOf("plain", "many", "few", "def"), requested)
    }

    @Test
    fun `原文模式切到渐隐时按视口请求`() {
        val requested = mutableListOf<String>()
        val vm = viewModel(translation = { _, ids ->
            requested += ids
            emptyFlow()
        })
        vm.onIntent(ReaderIntent.ViewportChanged("plain", listOf("plain", "many")))
        assertTrue(requested.isEmpty())
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        // 视口内的先发，视口之后的预取窗口（few、def）跟着发；code 是代码段、pending 未抽取，都不请求
        assertEquals(listOf("plain", "many", "few", "def"), requested)
    }
}
