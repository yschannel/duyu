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
