package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.model.SegmentRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 对照模式下按视口请求翻译（data-model.md 第 3 节、backend-api.md 第 3、5 节）：
 * 视口内先请求、再预取后面一批；首段先到先显示；失败的段落标注并可以重试；长请求有等待提示、可以取消。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderTranslationTest {
    private val scheduler = TestCoroutineScheduler()

    /** 每次 translate 调用：请求的段落 id，以及测试往里推结果的通道。 */
    private class Call(val ids: List<String>, val results: Channel<SegmentOutcome>) {
        var completed = false
        var cancelled = false
    }

    private val calls = mutableListOf<Call>()
    private val translation = DocumentTranslation { _, ids ->
        val call = Call(ids, Channel(Channel.UNLIMITED))
        calls += call
        call.results.consumeAsFlow().onCompletion { cause ->
            if (cause == null) call.completed = true else call.cancelled = true
        }
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** s0 还在分析术语，其余已抽取、没有译文。 */
    private fun paragraphs(count: Int) = List(count) { i ->
        val analyzing = i == 0
        ReaderParagraph(
            segmentId = "s$i",
            text = "Paragraph $i",
            role = SegmentRole.BODY,
            translation = if (analyzing) ParagraphTranslation.Analyzing else ParagraphTranslation.Pending,
            fingerprint = if (analyzing) null else "fp$i"
        )
    }

    private val source = FakeReaderSource(paragraphs(40))

    private fun viewModel() = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        source,
        translation = translation
    )

    private fun ReaderViewModel.translationOf(id: String) =
        state.value.paragraphs.first { it.segmentId == id }.translation

    private fun ready(id: String) = SegmentOutcome.Translated(
        id,
        "fp${id.drop(1)}",
        ParagraphTranslation.Ready("译文 $id", "model-x", "translate.v1", 0)
    )

    private fun ReaderViewModel.showBilingual(vararg visible: String) {
        onIntent(ReaderIntent.ViewportChanged(visible.first(), visible.toList()))
        onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
    }

    @Test
    fun `原文模式不请求；切到对照后先请求视口内、再预取后面 20 段，未抽取的段落不请求`() = runTest(scheduler) {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s0", listOf("s0", "s1", "s2")))
        assertTrue(calls.isEmpty())

        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))

        assertEquals(listOf(listOf("s1", "s2"), (3..22).map { "s$it" }), calls.map { it.ids })
        assertEquals(ParagraphTranslation.Analyzing, vm.translationOf("s0"))
        assertEquals(ParagraphTranslation.Waiting, vm.translationOf("s1"))
    }

    @Test
    fun `首段先到先显示，同一批的其他段落仍在等待`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1", "s2")

        calls[0].results.send(ready("s1"))

        assertEquals("译文 s1", (vm.translationOf("s1") as ParagraphTranslation.Ready).text)
        assertEquals(ParagraphTranslation.Waiting, vm.translationOf("s2"))
    }

    @Test
    fun `请求中的段落滚动时不重复请求；预取窗口跟着视口走，只补新进入窗口的`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1", "s2")

        vm.onIntent(ReaderIntent.ViewportChanged("s2", listOf("s2", "s3")))
        assertEquals(listOf("s23"), calls[2].ids)

        vm.onIntent(ReaderIntent.ViewportChanged("s3", listOf("s3")))
        assertEquals(3, calls.size)

        vm.onIntent(ReaderIntent.ViewportChanged("s30", listOf("s30")))
        assertEquals(listOf("s30"), calls[3].ids)
        assertEquals((31..39).map { "s$it" }, calls[4].ids)
    }

    @Test
    fun `无法翻译和暂时无法翻译分别标注；暂时无法翻译不自动重发，点重试才重发`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1", "s2")
        calls[0].results.send(SegmentOutcome.Blocked("s1"))
        calls[0].results.send(SegmentOutcome.Unavailable("s2"))
        calls[0].results.close()
        assertEquals(ParagraphTranslation.Blocked, vm.translationOf("s1"))
        assertEquals(ParagraphTranslation.Unavailable, vm.translationOf("s2"))

        vm.onIntent(ReaderIntent.ViewportChanged("s1", listOf("s1", "s2")))
        assertEquals(2, calls.size)

        vm.onIntent(ReaderIntent.RetryTranslation)
        assertEquals(listOf("s2"), calls[2].ids)
    }

    @Test
    fun `流结束时仍没有结果的段落标为暂时无法翻译，不会一直转圈`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1", "s2")

        calls[0].results.send(ready("s1"))
        calls[0].results.close()

        assertEquals(ParagraphTranslation.Unavailable, vm.translationOf("s2"))
        assertTrue(calls[0].completed)
    }

    @Test
    fun `等待超过 15 秒显示等待提示；取消后请求被取消、段落可重试、提示消失`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1")
        advanceTimeBy(ReaderViewModel.SLOW_TRANSLATION_MILLIS - 1)
        assertFalse(vm.state.value.translationSlow)
        advanceTimeBy(2)
        assertTrue(vm.state.value.translationSlow)

        vm.onIntent(ReaderIntent.CancelTranslation)

        assertTrue(calls.all { it.cancelled })
        assertFalse(vm.state.value.translationSlow)
        assertEquals(ParagraphTranslation.Unavailable, vm.translationOf("s1"))
    }

    @Test
    fun `只在内存里的译文（未知疑点 kind）重读段落后仍显示；指纹变了就作废`() = runTest(scheduler) {
        val vm = viewModel()
        vm.showBilingual("s1")
        calls[0].results.send(ready("s1"))

        vm.onIntent(ReaderIntent.RetryAnalysis) // 抽取跑完会重读段落；库里没有这份译文
        assertTrue(vm.translationOf("s1") is ParagraphTranslation.Ready)

        source.paragraphs = source.paragraphs.map { if (it.segmentId == "s1") it.copy(fingerprint = "changed") else it }
        vm.onIntent(ReaderIntent.RetryAnalysis)
        assertEquals(ParagraphTranslation.Waiting, vm.translationOf("s1"))
    }
}
