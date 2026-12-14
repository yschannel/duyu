package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import app.ferry.importer.AnalysisOutcome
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
import org.junit.Before
import org.junit.Test

/**
 * 长按全译的那一段不在渐隐的常规调度里（L2、L3 不显示译文）：重试和术语抽取完成后重读段落时，
 * 浮层开着就要把这一段一并请求，否则它一直停在"正在翻译"。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FullTranslationRetryTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val calls = mutableListOf<Pair<List<String>, Channel<SegmentOutcome>>>()
    private val translation = DocumentTranslation { _, ids ->
        val results = Channel<SegmentOutcome>(Channel.UNLIMITED)
        calls += ids to results
        results.consumeAsFlow()
    }
    private val analysisDone = CompletableDeferred<AnalysisOutcome>()

    private fun extracted(id: String) = ReaderParagraph(
        segmentId = id,
        text = "A heap is a tree.",
        role = SegmentRole.BODY,
        translation = ParagraphTranslation.Pending,
        fingerprint = "fp-$id",
        unmasteredTerms = 0
    )

    private fun analyzing(id: String) =
        ReaderParagraph(id, "A heap is a tree.", SegmentRole.BODY, ParagraphTranslation.Analyzing)

    private fun viewModel(source: FakeReaderSource) = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        source,
        analysis = { _, _ -> analysisDone.await() },
        translation = translation
    )

    private fun ReaderViewModel.fadeAtL3() {
        onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        onIntent(ReaderIntent.ViewportChanged("s0", listOf("s0", "s1")))
    }

    private fun ReaderViewModel.translationOf(id: String) =
        state.value.paragraphs.first { it.segmentId == id }.translation

    @Test
    fun `L3 段落长按后翻译失败，点重试会重发这一段`() {
        val vm = viewModel(FakeReaderSource(listOf(extracted("s0"), extracted("s1"))))
        vm.fadeAtL3()
        vm.onIntent(ReaderIntent.ShowFullTranslation("s1"))
        calls.single().second.apply {
            trySend(SegmentOutcome.Unavailable("s1"))
            close()
        }
        assertEquals(ParagraphTranslation.Unavailable, vm.translationOf("s1"))

        vm.onIntent(ReaderIntent.RetryTranslation)

        assertEquals(listOf(listOf("s1"), listOf("s1")), calls.map { it.first })
        val ready = ParagraphTranslation.Ready("译文 s1", "model-x", "translate.v1", 0)
        calls[1].second.trySend(SegmentOutcome.Translated("s1", "fp-s1", ready))
        assertEquals(ready, vm.translationOf("s1"))
    }

    @Test
    fun `浮层关掉后重试不再请求 L3 段落`() {
        val vm = viewModel(FakeReaderSource(listOf(extracted("s0"), extracted("s1"))))
        vm.fadeAtL3()
        vm.onIntent(ReaderIntent.ShowFullTranslation("s1"))
        calls.single().second.apply {
            trySend(SegmentOutcome.Unavailable("s1"))
            close()
        }
        vm.onIntent(ReaderIntent.DismissFullTranslation)

        vm.onIntent(ReaderIntent.RetryTranslation)

        assertEquals(1, calls.size)
    }

    @Test
    fun `浮层开在视口下方时，预取窗口仍从真实视口之后开始`() {
        val vm = viewModel(FakeReaderSource(List(30) { extracted("s$it") }))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        vm.onIntent(ReaderIntent.ViewportChanged("s0", (0..4).map { "s$it" }))
        vm.onIntent(ReaderIntent.ShowFullTranslation("s7"))
        assertEquals(listOf(listOf("s7")), calls.map { it.first })

        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L0_FULL)))

        val prefetch = ((5..24) - 7).map { "s$it" }
        assertEquals(listOf((0..4).map { "s$it" }, prefetch), calls.drop(1).map { it.first })
    }

    @Test
    fun `长按时还在分析术语的段落，抽取完成后补发这一段的请求`() {
        val source = FakeReaderSource(listOf(extracted("s0"), analyzing("s1")))
        val vm = viewModel(source)
        vm.fadeAtL3()
        vm.onIntent(ReaderIntent.ShowFullTranslation("s1"))
        assertEquals("没有指纹，不发请求", 0, calls.size)

        source.paragraphs = listOf(extracted("s0"), extracted("s1"))
        analysisDone.complete(AnalysisOutcome.Complete)

        assertEquals(listOf(listOf("s1")), calls.map { it.first })
    }
}
