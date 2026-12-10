package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.model.SegmentRole
import app.ferry.importer.AnalysisFailure
import app.ferry.importer.AnalysisOutcome
import app.ferry.importer.AnalysisProgress
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 打开文档时续跑术语抽取（data-model.md 第 6 节第 4 步）：每提交一批就重读段落，"正在分析术语"随之消失；
 * 失败时显示原因，可以重试。读原文不等抽取。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderAnalysisTest {
    private val source = FakeReaderSource(analyzing(3))
    private val calls = mutableListOf<String>()
    private var progress: (suspend (AnalysisProgress) -> Unit)? = null
    private var finish = CompletableDeferred<AnalysisOutcome>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        source,
        analysis = { docId, onProgress ->
            calls += docId
            progress = onProgress
            finish.await()
        }
    )

    private fun analyzing(count: Int) = List(count) { i ->
        ReaderParagraph("s$i", "Paragraph $i", SegmentRole.BODY, ParagraphTranslation.Analyzing)
    }

    private fun extracted(count: Int) = analyzing(count).map { it.copy(translation = ParagraphTranslation.Pending) }

    @Test
    fun originalTextIsReadableWhileAnalysisRuns() {
        val vm = viewModel()

        assertEquals(listOf("doc"), calls)
        assertEquals(3, vm.state.value.paragraphs.size)
        assertEquals(false, vm.state.value.loading)
    }

    @Test
    fun progressIsShownAndParagraphsReloadAfterEachBatch() = runTest {
        val vm = viewModel()
        progress!!(AnalysisProgress(0, 2))
        assertEquals(AnalysisStatus.Running(0, 2), vm.state.value.analysis)

        source.paragraphs = extracted(3)
        progress!!(AnalysisProgress(1, 2))

        assertEquals(AnalysisStatus.Running(1, 2), vm.state.value.analysis)
        assertEquals(List(3) { ParagraphTranslation.Pending }, vm.state.value.paragraphs.map { it.translation })
    }

    @Test
    fun completionClearsTheStatusAndKeepsModeAndAnchor() = runTest {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        vm.onIntent(ReaderIntent.ViewportChanged("s2"))
        progress!!(AnalysisProgress(0, 1))

        source.paragraphs = extracted(3)
        finish.complete(AnalysisOutcome.Complete)

        val state = vm.state.value
        assertNull(state.analysis)
        assertEquals(ReaderMode.BILINGUAL, state.mode)
        assertEquals("s2", state.anchorSegmentId)
        assertEquals(ParagraphTranslation.Pending, state.paragraphs.first().translation)
    }

    @Test
    fun failureIsShownAndRetryRunsAgain() {
        finish = CompletableDeferred(AnalysisOutcome.Failed(AnalysisFailure.OFFLINE))
        val vm = viewModel()
        assertEquals(AnalysisStatus.Failed(AnalysisFailure.OFFLINE), vm.state.value.analysis)

        finish = CompletableDeferred(AnalysisOutcome.Complete)
        vm.onIntent(ReaderIntent.RetryAnalysis)

        assertEquals(listOf("doc", "doc"), calls)
        assertNull(vm.state.value.analysis)
    }

    @Test
    fun retryWhileRunningIsIgnored() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.RetryAnalysis)

        assertEquals(listOf("doc"), calls)
    }

    @Test
    fun aBatchWaitingLongerThanTheThresholdShowsTheSlowHint() = runTest {
        val vm = viewModel()
        progress!!(AnalysisProgress(0, 2))

        advanceTimeBy(ReaderViewModel.SLOW_ANALYSIS_MILLIS - 1)
        assertEquals(AnalysisStatus.Running(0, 2, slow = false), vm.state.value.analysis)
        advanceTimeBy(2)
        assertEquals(AnalysisStatus.Running(0, 2, slow = true), vm.state.value.analysis)

        // 下一批开始时重新计时
        progress!!(AnalysisProgress(1, 2))
        assertEquals(AnalysisStatus.Running(1, 2, slow = false), vm.state.value.analysis)
    }

    @Test
    fun cancelStopsTheRunKeepsCommittedBatchesAndCanBeRetried() = runTest {
        var cancelled = false
        val vm = ReaderViewModel(
            SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
            source,
            analysis = { docId, onProgress ->
                calls += docId
                progress = onProgress
                try {
                    finish.await()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
        )
        progress!!(AnalysisProgress(0, 2))
        source.paragraphs = extracted(1) + analyzing(3).drop(1)
        progress!!(AnalysisProgress(1, 2))
        advanceTimeBy(ReaderViewModel.SLOW_ANALYSIS_MILLIS + 1)

        vm.onIntent(ReaderIntent.CancelAnalysis)

        assertTrue("抽取协程应被取消", cancelled)
        assertEquals(AnalysisStatus.Cancelled, vm.state.value.analysis)
        assertEquals(ParagraphTranslation.Pending, vm.state.value.paragraphs.first().translation)
        assertEquals(ParagraphTranslation.Analyzing, vm.state.value.paragraphs.last().translation)
        // 取消后计时器也停了，不会再冒出"较慢"
        advanceTimeBy(ReaderViewModel.SLOW_ANALYSIS_MILLIS * 2)
        assertEquals(AnalysisStatus.Cancelled, vm.state.value.analysis)

        finish = CompletableDeferred(AnalysisOutcome.Complete)
        vm.onIntent(ReaderIntent.RetryAnalysis)
        assertEquals(listOf("doc", "doc"), calls)
        assertNull(vm.state.value.analysis)
    }

    /** 取消后重试，新一轮里一批又等太久时，等待提示和"取消"照样出现（Codex 第 1 轮后续改进）。 */
    @Test
    fun retryAfterCancelStartsTimingAgain() = runTest {
        val vm = viewModel()
        progress!!(AnalysisProgress(0, 2))
        vm.onIntent(ReaderIntent.CancelAnalysis)
        assertEquals(AnalysisStatus.Cancelled, vm.state.value.analysis)

        vm.onIntent(ReaderIntent.RetryAnalysis)
        progress!!(AnalysisProgress(0, 2))
        assertEquals(AnalysisStatus.Running(0, 2, slow = false), vm.state.value.analysis)
        advanceTimeBy(ReaderViewModel.SLOW_ANALYSIS_MILLIS + 1)

        assertEquals(listOf("doc", "doc"), calls)
        assertEquals(AnalysisStatus.Running(0, 2, slow = true), vm.state.value.analysis)
    }

    @Test
    fun cancelWhenNothingRunsChangesNothing() {
        finish = CompletableDeferred(AnalysisOutcome.Failed(AnalysisFailure.OFFLINE))
        val vm = viewModel()

        vm.onIntent(ReaderIntent.CancelAnalysis)

        assertEquals(AnalysisStatus.Failed(AnalysisFailure.OFFLINE), vm.state.value.analysis)
    }
}
