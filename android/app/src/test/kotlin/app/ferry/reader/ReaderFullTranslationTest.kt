package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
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
import org.junit.Before
import org.junit.Test

/** 长按全译（t-18-fade-ui.md 第 6 节）：只是看一眼，不改层级；显示原文的段落按需请求这一段的译文。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderFullTranslationTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val requested = mutableListOf<List<String>>()

    private fun paragraph(id: String, role: SegmentRole = SegmentRole.BODY) = ReaderParagraph(
        segmentId = id,
        text = "A heap is a tree.",
        role = role,
        translation = ParagraphTranslation.Pending,
        fingerprint = "fp-$id",
        unmasteredTerms = 0
    )

    private fun viewModel() = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        FakeReaderSource(listOf(paragraph("s0"), paragraph("s1"), paragraph("code", SegmentRole.CODE))),
        translation = DocumentTranslation { _, ids ->
            requested += ids
            emptyFlow()
        }
    )

    private fun ReaderViewModel.fadeAtL3() {
        onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        onIntent(ReaderIntent.ViewportChanged("s0", listOf("s0", "s1")))
    }

    @Test
    fun `长按 L3 段落：打开浮层并只请求这一段的译文，层级不变`() {
        val vm = viewModel()
        vm.fadeAtL3()
        assertEquals("L3 不请求译文", emptyList<List<String>>(), requested)
        val levels = vm.state.value.paragraphs.map { it.fadeLevel }

        vm.onIntent(ReaderIntent.ShowFullTranslation("s1"))

        assertEquals("s1", vm.state.value.fullTranslationId)
        assertEquals(listOf(listOf("s1")), requested)
        assertEquals(levels, vm.state.value.paragraphs.map { it.fadeLevel })
        assertEquals(Density.Manual(FadeLevel.L3_ORIGINAL), vm.state.value.density)
    }

    @Test
    fun `收起、切换模式都关掉浮层`() {
        val vm = viewModel()
        vm.fadeAtL3()
        vm.onIntent(ReaderIntent.ShowFullTranslation("s0"))
        vm.onIntent(ReaderIntent.DismissFullTranslation)
        assertNull(vm.state.value.fullTranslationId)

        vm.onIntent(ReaderIntent.ShowFullTranslation("s0"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        assertNull(vm.state.value.fullTranslationId)
    }

    @Test
    fun `代码、公式、标题段和不认识的段落长按不打开浮层`() {
        val vm = viewModel()
        vm.fadeAtL3()
        vm.onIntent(ReaderIntent.ShowFullTranslation("code"))
        vm.onIntent(ReaderIntent.ShowFullTranslation("nope"))
        assertNull(vm.state.value.fullTranslationId)
        assertEquals(emptyList<List<String>>(), requested)
    }

    @Test
    fun `浮层不出现在原文和对照模式`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ShowFullTranslation("s0"))
        assertNull(vm.state.value.fullTranslationId)
    }
}
