package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.importer.AnalysisOutcome
import app.ferry.importer.AnalysisProgress
import app.ferry.term.TermCardLoader
import app.ferry.term.TermCardSource
import app.ferry.term.TermCardState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 打开文档时续跑术语抽取；生产实现是 TermAnalyzer::resume。 */
fun interface DocumentAnalysis {
    suspend fun resume(docId: String, onProgress: suspend (AnalysisProgress) -> Unit): AnalysisOutcome
}

/**
 * 阅读页（UDF / MVI）：界面只发 [ReaderIntent]，只读 [state]。
 * 打开文档先读出原文，再续跑术语抽取（data-model.md 第 6 节第 4 步）：每提交一批就重读段落，失败可以重试。
 * 对照模式下按视口请求翻译（data-model.md 第 3 节），由 [TranslationScheduler] 调度；渐隐模式下只为
 * 显示译文的段落（L0、L1 的正文段）请求，层级由 [FadeLevels] 调 decideFadeLevel 算出；离开页面时
 * viewModelScope 取消，进行中的请求随之取消（OkHttp 调用也取消，见 core/network 的 CallCancellation）。
 */
@HiltViewModel
class ReaderViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val source: ReaderSource,
    private val analysis: DocumentAnalysis = DocumentAnalysis { _, _ -> AnalysisOutcome.Complete },
    translation: DocumentTranslation = DocumentTranslation { _, _ -> emptyFlow() },
    terms: TermCardSource = TermCardSource { null }
) : ViewModel() {
    private val docId: String = checkNotNull(savedStateHandle[ARG_DOC_ID]) { "reader needs $ARG_DOC_ID" }

    private val fadeLevels = FadeLevels()
    private val _state = MutableStateFlow(ReaderState(coldStart = fadeLevels.coldStart))
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var analysisJob: Job? = null

    /** 当前这批抽取的等待计时；到点把进度换成等待提示加"取消"。 */
    private var analysisSlowTimer: Job? = null

    /** 从库里读出的段落（底稿）；界面看到的是叠上翻译状态之后的 [ReaderState.paragraphs]。 */
    private var base: List<ReaderParagraph> = emptyList()
    private var visible: Set<String> = emptySet()
    private val translations =
        TranslationScheduler(viewModelScope, translation, docId, SLOW_TRANSLATION_MILLIS, ::publish)
    private val termCards = TermCardLoader(viewModelScope, terms) { card -> _state.update { it.copy(termCard = card) } }
    private val anchors = ModeAnchor()
    private val densities = DensityControl()

    init {
        viewModelScope.launch {
            val title = source.title(docId).orEmpty()
            base = source.load(docId)
            _state.update {
                it.copy(loading = false, title = title, anchorSegmentId = base.firstOrNull()?.segmentId)
            }
            publish()
            runAnalysis()
        }
    }

    fun onIntent(intent: ReaderIntent) = when (intent) {
        is ReaderIntent.SetMode -> {
            _state.update { anchors.setMode(it, intent.mode).copy(fullTranslationId = null) }
            requestTranslations()
        }
        is ReaderIntent.RestoreMode -> {
            _state.update { anchors.restoreMode(it, intent.mode) }
            requestTranslations()
        }
        is ReaderIntent.SetDensity,
        ReaderIntent.Tired,
        ReaderIntent.ResumeFade,
        is ReaderIntent.RestoreDensity,
        is ReaderIntent.ShowFullTranslation,
        ReaderIntent.DismissFullTranslation -> onFadeIntent(intent)
        is ReaderIntent.ScrollHandled -> _state.update { anchors.scrollHandled(it, intent) }
        is ReaderIntent.ViewportChanged -> viewportChanged(intent)
        ReaderIntent.RetryAnalysis -> runAnalysis()
        ReaderIntent.CancelAnalysis -> cancelAnalysis()
        ReaderIntent.RetryTranslation -> {
            translations.clearUnavailable()
            requestTranslations()
        }
        ReaderIntent.CancelTranslation -> translations.cancelAll()
        is ReaderIntent.OpenTerm -> termCards.open(intent.termId, _state.value.title) { base }
        ReaderIntent.CloseTermCard -> termCards.close()
        ReaderIntent.JumpToTermSource -> jumpToTermSource()
    }

    /** 复用切换模式的滚动请求：把原句所在段落放到视口顶部，并以它为新的锚点。 */
    private fun jumpToTermSource() {
        val ready = _state.value.termCard as? TermCardState.Ready ?: return
        val segmentId = ready.card.source?.segmentId ?: return
        _state.update { anchors.jumpTo(it, segmentId).copy(termCard = null) }
    }

    private fun runAnalysis() {
        if (analysisJob?.isActive == true) return
        analysisJob = viewModelScope.launch {
            val outcome = analysis.resume(docId) { progress ->
                _state.update { it.copy(analysis = AnalysisStatus.Running(progress.done, progress.total)) }
                restartAnalysisSlowTimer(progress)
                if (progress.done > 0) reload()
            }
            analysisSlowTimer?.cancel()
            reload()
            _state.update {
                it.copy(analysis = (outcome as? AnalysisOutcome.Failed)?.let { f -> AnalysisStatus.Failed(f.reason) })
            }
        }
    }

    /** 每批开始时重新计时；全部提交后不再计时。 */
    private fun restartAnalysisSlowTimer(progress: AnalysisProgress) {
        analysisSlowTimer?.cancel()
        if (progress.done >= progress.total) return
        analysisSlowTimer = viewModelScope.launch {
            delay(SLOW_ANALYSIS_MILLIS)
            _state.update { s ->
                val running = s.analysis as? AnalysisStatus.Running ?: return@update s
                s.copy(analysis = running.copy(slow = true))
            }
        }
    }

    /**
     * 取消进行中的抽取：协程取消会一路取消到 OkHttp 调用（core/network 的 CallCancellation）。
     * 已提交的批次各自在 ExtractionWriter 的事务里写完，不受影响；正在写的那批事务回滚，重试时整批重发。
     */
    private fun cancelAnalysis() {
        if (analysisJob?.isActive != true) return
        analysisJob?.cancel()
        analysisSlowTimer?.cancel()
        _state.update { it.copy(analysis = AnalysisStatus.Cancelled) }
    }

    /** 重读段落（抽取改变了哪些段落"正在分析术语"、翻译写入了哪些缓存）；模式和锚点不变。 */
    private suspend fun reload() {
        base = source.load(docId)
        requestTranslations()
        publish()
    }

    /** 把底稿、翻译状态和渐隐层级合成界面状态。 */
    private fun publish() {
        _state.update {
            val paragraphs = fadeLevels.apply(translations.apply(base), it.density)
            it.copy(paragraphs = paragraphs, translationSlow = translations.slow)
        }
    }

    /**
     * 对照模式下按视口请求；渐隐模式下只请求要显示译文的段落（L0、L1，且不是标题、代码、公式）。
     * 长按全译浮层开着时，那一段也算要显示译文（重试、抽取完成后重读段落都会经过这里）。
     * 原文模式不显示译文，不花额度。
     */
    private fun requestTranslations() {
        when (_state.value.mode) {
            ReaderMode.ORIGINAL -> return
            ReaderMode.BILINGUAL -> translations.request(base, visible)
            ReaderMode.FADE -> {
                val shown = fadeLevels.apply(base, _state.value.density)
                    .filter { it.role !in ORIGINAL_ONLY_ROLES && it.fadeLevel in TRANSLATED_LEVELS }
                    .mapTo(HashSet()) { it.segmentId }
                translations.request(base, visible) { it.segmentId in shown }
                // 浮层段单独请求：并进 visible 会把预取窗口的起点推到它后面
                _state.value.fullTranslationId?.let { full ->
                    translations.request(base, setOf(full)) { it.segmentId == full }
                }
            }
        }
        publish()
    }

    /**
     * 密度（滑杆、累了、恢复、进程重建交还，见 [DensityControl]）和长按全译（第 6 节）。全译浮层只在渐隐模式下、
     * 对正文段（不是标题、代码、公式）打开；不改密度和层级，显示原文的段落（L2、L3）这时才请求这一段的译文。
     */
    private fun onFadeIntent(intent: ReaderIntent) {
        when (intent) {
            ReaderIntent.DismissFullTranslation -> _state.update { it.copy(fullTranslationId = null) }
            is ReaderIntent.ShowFullTranslation -> {
                val id = intent.segmentId
                val paragraph = base.firstOrNull { it.segmentId == id }
                val opens = _state.value.mode == ReaderMode.FADE &&
                    paragraph != null &&
                    paragraph.role !in ORIGINAL_ONLY_ROLES
                if (opens) {
                    _state.update { it.copy(fullTranslationId = id) }
                    translations.request(base, setOf(id)) { it.segmentId == id }
                    publish()
                }
            }
            else -> {
                _state.update { densities.apply(it, intent) }
                publish()
                requestTranslations()
            }
        }
    }

    private fun viewportChanged(intent: ReaderIntent.ViewportChanged) {
        val ids = base.mapTo(HashSet()) { it.segmentId }
        _state.update { anchors.viewport(it, intent.topSegmentId, ids) }
        visible = intent.visibleSegmentIds.filterTo(HashSet()) { it in ids }
        requestTranslations()
    }

    companion object {
        const val ARG_DOC_ID = "docId"

        /** 渐隐模式下显示译文的层级（第 3 节）；L2、L3 显示原文。 */
        private val TRANSLATED_LEVELS = setOf(FadeLevel.L0_FULL, FadeLevel.L1_TERMS_KEPT)

        /** 翻译请求等待超过这么久就显示等待提示和"取消"（服务端单段最长 300 秒，backend 网关超时）。 */
        const val SLOW_TRANSLATION_MILLIS = 15_000L

        /** 一批抽取等待超过这么久就显示等待提示和"取消"（一批最长约 11 分钟，见 OkHttp 读超时）。 */
        const val SLOW_ANALYSIS_MILLIS = 15_000L
    }
}
