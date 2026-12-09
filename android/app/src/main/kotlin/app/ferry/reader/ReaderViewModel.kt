package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ferry.importer.AnalysisOutcome
import app.ferry.importer.AnalysisProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 打开文档时续跑术语抽取；生产实现是 TermAnalyzer::resume。 */
fun interface DocumentAnalysis {
    suspend fun resume(docId: String, onProgress: suspend (AnalysisProgress) -> Unit): AnalysisOutcome
}

/**
 * 阅读页（UDF / MVI）：界面只发 [ReaderIntent]，只读 [state]。
 * 打开文档先读出原文，再续跑术语抽取（data-model.md 第 6 节第 4 步）：每提交一批就重读段落，失败可以重试。
 */
@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val source: ReaderSource,
    private val analysis: DocumentAnalysis = DocumentAnalysis { _, _ -> AnalysisOutcome.Complete }
) : ViewModel() {
    private val docId: String = checkNotNull(savedStateHandle[ARG_DOC_ID]) { "reader needs $ARG_DOC_ID" }

    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var analysisJob: Job? = null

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
            runAnalysis()
        }
    }

    fun onIntent(intent: ReaderIntent) = when (intent) {
        is ReaderIntent.SetMode -> setMode(intent.mode)
        is ReaderIntent.ViewportChanged -> viewportChanged(intent.topSegmentId)
        ReaderIntent.RetryAnalysis -> runAnalysis()
    }

    private fun runAnalysis() {
        if (analysisJob?.isActive == true) return
        analysisJob = viewModelScope.launch {
            val outcome = analysis.resume(docId) { progress ->
                _state.update { it.copy(analysis = AnalysisStatus.Running(progress.done, progress.total)) }
                if (progress.done > 0) reload()
            }
            reload()
            _state.update {
                it.copy(analysis = (outcome as? AnalysisOutcome.Failed)?.let { f -> AnalysisStatus.Failed(f.reason) })
            }
        }
    }

    /** 重读段落（抽取改变了哪些段落"正在分析术语"）；模式和锚点不变。 */
    private suspend fun reload() {
        val paragraphs = source.load(docId)
        _state.update { it.copy(paragraphs = paragraphs) }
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
