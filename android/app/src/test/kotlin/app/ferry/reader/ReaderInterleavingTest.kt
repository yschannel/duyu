package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * T-18a 转入的交错用例：挂起加载期间进程恢复、恢复后读者主动选模式、
 * 对照请求在途时切到 L3、指纹变化后再切 L1（旧指纹的迟到结果不能显示）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderInterleavingTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** load 挂起到测试放行为止。 */
    private class GatedSource(var paragraphs: List<ReaderParagraph>) : ReaderSource {
        val gate = CompletableDeferred<Unit>()

        override suspend fun title(docId: String): String = "Chapter"

        override suspend fun load(docId: String): List<ReaderParagraph> {
            gate.await()
            return paragraphs
        }
    }

    private fun paragraph(id: String, fingerprint: String) = ReaderParagraph(
        segmentId = id,
        text = "A heap is a tree.",
        role = SegmentRole.BODY,
        translation = ParagraphTranslation.Pending,
        fingerprint = fingerprint,
        unmasteredTerms = 0
    )

    private val calls = mutableListOf<Pair<List<String>, Channel<SegmentOutcome>>>()
    private val translation = DocumentTranslation { _, ids ->
        val results = Channel<SegmentOutcome>(Channel.UNLIMITED)
        calls += ids to results
        results.consumeAsFlow()
    }

    private fun viewModel(source: ReaderSource) =
        ReaderViewModel(SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")), source, translation = translation)

    private fun ReaderViewModel.paragraph(id: String) = state.value.paragraphs.first { it.segmentId == id }

    @Test
    fun `加载挂起期间交还的模式和密度在加载完成后仍生效`() {
        val source = GatedSource(listOf(paragraph("s0", "a"), paragraph("s1", "a")))
        val vm = viewModel(source)
        vm.onIntent(ReaderIntent.RestoreMode(ReaderMode.FADE))
        vm.onIntent(ReaderIntent.RestoreDensity(Density.Manual(FadeLevel.L2_GLOSSED), null))
        assertTrue(vm.state.value.loading)

        source.gate.complete(Unit)

        assertEquals(false, vm.state.value.loading)
        assertEquals(ReaderMode.FADE, vm.state.value.mode)
        assertEquals(Density.Manual(FadeLevel.L2_GLOSSED), vm.state.value.density)
        assertEquals(listOf(FadeLevel.L2_GLOSSED, FadeLevel.L2_GLOSSED), vm.state.value.paragraphs.map { it.fadeLevel })
    }

    @Test
    fun `交还模式之后读者主动选模式：照常切换并发出滚动请求`() {
        val vm = viewModel(FakeReaderSource(listOf(paragraph("s0", "a"))))
        vm.onIntent(ReaderIntent.RestoreMode(ReaderMode.BILINGUAL))
        assertEquals("交还模式不发滚动请求", null, vm.state.value.scrollRequest)
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        assertEquals(ReaderMode.FADE, vm.state.value.mode)
        assertEquals("s0", vm.state.value.scrollRequest?.segmentId)
    }

    @Test
    fun `对照请求在途时切到 L3，指纹变化后再切 L1：按新指纹重发，旧结果迟到也不显示`() {
        val source = FakeReaderSource(listOf(paragraph("s0", "a")))
        val vm = viewModel(source)
        vm.onIntent(ReaderIntent.ViewportChanged("s0", listOf("s0")))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        assertEquals(listOf(listOf("s0")), calls.map { it.first })

        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        source.paragraphs = listOf(paragraph("s0", "b"))
        vm.onIntent(ReaderIntent.RetryAnalysis) // 抽取跑完会重读段落：指纹变成 b
        assertEquals("b", vm.paragraph("s0").fingerprint)

        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L1_TERMS_KEPT)))
        assertEquals("按新指纹重发", 2, calls.size)
        assertEquals(ParagraphTranslation.Waiting, vm.paragraph("s0").translation)

        val stale = ParagraphTranslation.Ready("旧译文", "model-x", "translate.v1", 0)
        calls[0].second.trySend(SegmentOutcome.Translated("s0", "a", stale))
        calls[0].second.close()
        assertEquals("旧指纹的结果不显示", ParagraphTranslation.Waiting, vm.paragraph("s0").translation)

        val fresh = ParagraphTranslation.Ready("新译文", "model-x", "translate.v1", 0)
        calls[1].second.trySend(SegmentOutcome.Translated("s0", "b", fresh))
        assertEquals(fresh, vm.paragraph("s0").translation)
        assertEquals(FadeLevel.L1_TERMS_KEPT, vm.paragraph("s0").fadeLevel)
    }
}
