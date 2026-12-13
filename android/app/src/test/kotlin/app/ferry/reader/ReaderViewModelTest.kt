package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(paragraphs: List<ReaderParagraph> = sampleParagraphs(5)) =
        ReaderViewModel(SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")), FakeReaderSource(paragraphs))

    @Test
    fun loadsParagraphsOfTheDocumentInOrder() {
        val vm = viewModel()
        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals(listOf("s0", "s1", "s2", "s3", "s4"), state.paragraphs.map { it.segmentId })
        assertEquals(ReaderMode.ORIGINAL, state.mode)
        assertEquals("Chapter 6", state.title)
    }

    @Test
    fun startsAtFirstParagraphWithoutScrollRequest() {
        val state = viewModel().state.value
        assertEquals("s0", state.anchorSegmentId)
        assertNull(state.scrollRequest)
    }

    @Test
    fun switchingModeKeepsTheTopParagraphAsAnchor() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s3"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        val state = vm.state.value
        assertEquals(ReaderMode.BILINGUAL, state.mode)
        assertEquals("s3", state.anchorSegmentId)
        assertEquals("s3", state.scrollRequest?.segmentId)
    }

    @Test
    fun eachSwitchIssuesANewScrollRequest() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s2"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        val first = vm.state.value.scrollRequest
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.ORIGINAL))
        val second = vm.state.value.scrollRequest
        assertEquals("s2", second?.segmentId)
        assert(first != second) { "同一锚点的两次切换必须是不同的滚动请求，否则界面不会再次滚动" }
    }

    /** 界面滚完回报 ScrollHandled：只消费同一个请求；回报的是旧请求时，新请求留着。 */
    @Test
    fun scrollHandledConsumesOnlyTheMatchingRequest() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s2"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        val first = checkNotNull(vm.state.value.scrollRequest)
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        val second = checkNotNull(vm.state.value.scrollRequest)

        vm.onIntent(ReaderIntent.ScrollHandled(first, landedTopSegmentId = "s2"))
        assertEquals(second, vm.state.value.scrollRequest)
        vm.onIntent(ReaderIntent.ScrollHandled(second, landedTopSegmentId = "s2"))
        assertNull(vm.state.value.scrollRequest)

        vm.onIntent(ReaderIntent.SetMode(ReaderMode.ORIGINAL))
        assertTrue("消费后再切换，序号仍要递增", checkNotNull(vm.state.value.scrollRequest).seq > second.seq)
    }

    /** 恢复的模式只对还没选过模式的新 ViewModel 生效，而且不发滚动请求（位置由列表状态自己找回）。 */
    @Test
    fun restoredModeAppliesOnlyToAFreshViewModelWithoutScrolling() {
        val fresh = viewModel()
        fresh.onIntent(ReaderIntent.RestoreMode(ReaderMode.BILINGUAL))
        assertEquals(ReaderMode.BILINGUAL, fresh.state.value.mode)
        assertNull(fresh.state.value.scrollRequest)

        val chosen = viewModel()
        chosen.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        chosen.onIntent(ReaderIntent.RestoreMode(ReaderMode.BILINGUAL))
        assertEquals(ReaderMode.FADE, chosen.state.value.mode)
    }

    /** 文末滚不到顶的锚点：界面回报落点顶部不是锚点时，紧接着的同一落点视口回报不改锚点；读者往上滚后照常跟随。 */
    @Test
    fun anchorPinnedAtTheEndUntilTheReaderScrolls() {
        val vm = viewModel(sampleParagraphs(10))
        vm.onIntent(ReaderIntent.ViewportChanged("s9"))
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
        val request = checkNotNull(vm.state.value.scrollRequest)

        vm.onIntent(ReaderIntent.ViewportChanged("s6"))
        vm.onIntent(ReaderIntent.ScrollHandled(request, landedTopSegmentId = "s6"))
        assertEquals("s9", vm.state.value.anchorSegmentId)
        vm.onIntent(ReaderIntent.ViewportChanged("s6", listOf("s6", "s7", "s8", "s9")))
        assertEquals("s9", vm.state.value.anchorSegmentId)

        vm.onIntent(ReaderIntent.ViewportChanged("s5"))
        assertEquals("s5", vm.state.value.anchorSegmentId)
    }

    @Test
    fun choosingTheCurrentModeChangesNothing() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("s1"))
        val before = vm.state.value
        vm.onIntent(ReaderIntent.SetMode(ReaderMode.ORIGINAL))
        assertEquals(before, vm.state.value)
    }

    @Test
    fun unknownViewportSegmentIsIgnored() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.ViewportChanged("not-in-document"))
        assertEquals("s0", vm.state.value.anchorSegmentId)
    }

    @Test
    fun emptyDocumentHasNoAnchor() {
        val state = viewModel(emptyList()).state.value
        assertFalse(state.loading)
        assertNull(state.anchorSegmentId)
    }
}
