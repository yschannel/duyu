package app.ferry.importer

import app.ferry.core.domain.pdf.UnsupportedReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {
    private val picked = mutableListOf<String>()
    private var result = CompletableDeferred<ImportOutcome>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ImportViewModel { uri, courseId ->
        picked += "$courseId:$uri"
        result.await()
    }

    @Test
    fun startsIdle() = assertEquals(ImportState.Idle, viewModel().state.value)

    @Test
    fun pickingAFileShowsImportingThenOpensTheDocument() {
        val vm = viewModel()

        vm.onIntent(ImportIntent.Picked("content://a", "c-1"))
        assertEquals(ImportState.Importing, vm.state.value)

        result.complete(ImportOutcome.Opened("doc-1", created = true))
        assertEquals(ImportState.Opened("doc-1"), vm.state.value)
        assertEquals(listOf("c-1:content://a"), picked)
    }

    @Test
    fun secondPickWhileImportingIsIgnored() {
        val vm = viewModel()
        vm.onIntent(ImportIntent.Picked("content://a", "c-1"))
        vm.onIntent(ImportIntent.Picked("content://b", "c-1"))

        assertEquals(listOf("c-1:content://a"), picked)
    }

    @Test
    fun failuresAreShownAndCanBeDismissed() {
        val cases = mapOf(
            ImportOutcome.Unsupported(UnsupportedReason.SCANNED) to ImportFailure.SCANNED,
            ImportOutcome.Unsupported(UnsupportedReason.TOO_MANY_PAGES) to ImportFailure.TOO_MANY_PAGES,
            ImportOutcome.Unsupported(UnsupportedReason.ENCRYPTED) to ImportFailure.ENCRYPTED,
            ImportOutcome.Unsupported(UnsupportedReason.UNREADABLE) to ImportFailure.UNREADABLE,
            ImportOutcome.TooLarge to ImportFailure.TOO_LARGE,
            ImportOutcome.ReadFailed to ImportFailure.READ_FAILED
        )
        for ((outcome, failure) in cases) {
            result = CompletableDeferred(outcome)
            val vm = viewModel()
            vm.onIntent(ImportIntent.Picked("content://x", "c-1"))
            assertEquals(ImportState.Failed(failure), vm.state.value)

            vm.onIntent(ImportIntent.Dismiss)
            assertEquals(ImportState.Idle, vm.state.value)
        }
    }

    @Test
    fun openedStateIsConsumedOnce() {
        result = CompletableDeferred(ImportOutcome.Opened("doc-1", created = false))
        val vm = viewModel()
        vm.onIntent(ImportIntent.Picked("content://a", "c-1"))

        vm.onIntent(ImportIntent.Navigated)
        assertEquals(ImportState.Idle, vm.state.value)
    }
}
