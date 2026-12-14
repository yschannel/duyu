package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.model.Authority
import app.ferry.core.model.SegmentRole
import app.ferry.term.TermCard
import app.ferry.term.TermCardSource
import app.ferry.term.TermCardState
import app.ferry.term.TermSense
import app.ferry.term.TermSourceRef
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 点术语弹卡、关卡、点出处跳回原句（F7 必做）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderTermCardTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val heap = TermSense("heap", "heap", "堆", "满足堆性质的完全二叉树", Authority.STANDARD)

    private val paragraphs = listOf(
        ReaderParagraph("s0", "Intro.", SegmentRole.HEADING, ParagraphTranslation.Pending, page = 1),
        ReaderParagraph(
            "s1",
            "A heap is a tree. More.",
            SegmentRole.BODY,
            ParagraphTranslation.Pending,
            page = 7,
            terms = listOf(TermSpan("heap", 2, 6))
        ),
        ReaderParagraph(
            "s2",
            "Use a heap.",
            SegmentRole.BODY,
            ParagraphTranslation.Pending,
            page = 9,
            terms = listOf(TermSpan("heap", 6, 10))
        )
    )

    private fun viewModel(terms: TermCardSource = TermCardSource { id -> heap.takeIf { id == "heap" } }) =
        ReaderViewModel(
            SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
            FakeReaderSource(paragraphs, title = "Chapter 6"),
            terms = terms
        )

    @Test
    fun tappingATermShowsTheChosenSenseAndTheFirstOccurrence() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        val expected = TermCard(heap, "Chapter 6", TermSourceRef("s1", 7, "A heap is a tree."))
        assertEquals(TermCardState.Ready(expected), vm.state.value.termCard)
    }

    @Test
    fun cardIsLoadingUntilTheTermArrives() {
        val gate = CompletableDeferred<TermSense?>()
        val vm = viewModel(terms = { gate.await() })
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        assertEquals(TermCardState.Loading, vm.state.value.termCard)
        gate.complete(heap)
        assertEquals("s1", (vm.state.value.termCard as TermCardState.Ready).card.source?.segmentId)
    }

    @Test
    fun missingTermShowsMissing() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.OpenTerm("gone"))
        assertEquals(TermCardState.Missing, vm.state.value.termCard)
    }

    @Test
    fun aSecondTapReplacesAnUnfinishedFirstOne() {
        val slow = CompletableDeferred<TermSense?>()
        val tree = heap.copy(termId = "tree", lemma = "tree")
        val vm = viewModel(terms = { id -> if (id == "heap") slow.await() else tree })
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.OpenTerm("tree"))
        slow.complete(heap)
        assertEquals("tree", (vm.state.value.termCard as TermCardState.Ready).card.sense.termId)
    }

    @Test
    fun closingTheCardWhileLoadingKeepsItClosed() {
        val gate = CompletableDeferred<TermSense?>()
        val vm = viewModel(terms = { gate.await() })
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.CloseTermCard)
        gate.complete(heap)
        assertNull(vm.state.value.termCard)
    }

    @Test
    fun jumpingToTheSourceClosesTheCardAndScrollsItsParagraphToTheTop() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s2"))
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.JumpToTermSource)
        val state = vm.state.value
        assertNull(state.termCard)
        assertEquals("s1", state.scrollRequest?.segmentId)
        assertEquals("s1", state.anchorSegmentId)
    }

    /**
     * T-18a Codex 第 1 轮：切换模式发出请求 A（目标 s2），还没滚完就跳回原句发出请求 B（目标 s1）；
     * A 的回报晚到（落点 s0）时不能改锚点、不能钉住落点，请求 B 也要留着。
     */
    @Test
    fun aLateScrollHandledForAnOlderRequestChangesNothing() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s2"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        val a = checkNotNull(vm.state.value.scrollRequest)
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.JumpToTermSource)
        val afterJump = vm.state.value
        val b = checkNotNull(afterJump.scrollRequest)
        assertEquals("s1", b.segmentId)

        vm.onIntent(ReaderIntent.ScrollHandled(a, landedTopSegmentId = "s0"))
        assertEquals(afterJump, vm.state.value)
        // 旧回报没有钉住 s0：读者滚到 s0 时锚点照常跟随
        vm.onIntent(ReaderIntent.ScrollHandled(b, landedTopSegmentId = "s1"))
        vm.onIntent(ReaderIntent.ViewportChanged("s0"))
        assertEquals("s0", vm.state.value.anchorSegmentId)
    }

    @Test
    fun jumpingTwiceToTheSameSourceScrollsAgain() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.JumpToTermSource)
        val first = vm.state.value.scrollRequest
        vm.onIntent(ReaderIntent.OpenTerm("heap"))
        vm.onIntent(ReaderIntent.JumpToTermSource)
        assert(first != vm.state.value.scrollRequest) { "读者滚走后再点出处，必须再滚一次" }
    }

    @Test
    fun jumpWithoutAReadyCardChangesNothing() {
        val vm = viewModel()
        val before = vm.state.value
        vm.onIntent(ReaderIntent.JumpToTermSource)
        assertEquals(before, vm.state.value)
    }
}
