package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 阅读页（UDF / MVI）：界面只发 [ReaderIntent]，只读 [state]。 */
@HiltViewModel
class ReaderViewModel @Inject constructor(savedStateHandle: SavedStateHandle, private val source: ReaderSource) :
    ViewModel() {
    private val docId: String = checkNotNull(savedStateHandle[ARG_DOC_ID]) { "reader needs $ARG_DOC_ID" }

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val title = source.title(docId).orEmpty()
            val paragraphs = source.load(docId)
            _state.update {
                it.copy(
                    loading = false,
                    title = title,
                    paragraphs = paragraphs,
                    anchorSegmentId = paragraphs.firstOrNull()?.segmentId
                )
            }
        }
    }

    fun onIntent(intent: ReaderIntent) = when (intent) {
        is ReaderIntent.SetMode -> setMode(intent.mode)
        is ReaderIntent.ViewportChanged -> viewportChanged(intent.topSegmentId)
    }

    private fun setMode(mode: ReaderMode) = _state.update { s ->
        if (s.mode == mode) return@update s
        val request = s.anchorSegmentId?.let { ScrollRequest(it, (s.scrollRequest?.seq ?: 0) + 1) }
        s.copy(mode = mode, scrollRequest = request ?: s.scrollRequest)
    }

    private fun viewportChanged(segmentId: String) = _state.update { s ->
        if (s.paragraphs.none { it.segmentId == segmentId }) s else s.copy(anchorSegmentId = segmentId)
    }

    companion object {
        const val ARG_DOC_ID = "docId"
    }
}
