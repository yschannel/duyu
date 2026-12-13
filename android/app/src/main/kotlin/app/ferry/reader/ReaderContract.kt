package app.ferry.reader

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermUsage
import app.ferry.importer.AnalysisFailure
import app.ferry.term.TermCardState

/** 阅读模式。渐隐模式由 T-18 加入。 */
enum class ReaderMode { ORIGINAL, BILINGUAL }

/** 一个段落在对照模式下能显示什么（data-model.md 第 3 节）。 */
sealed interface ParagraphTranslation {
    /** 还没抽取术语（termsExtractedAt == null）：只显示原文，标注"正在分析术语"，不请求翻译。 */
    data object Analyzing : ParagraphTranslation

    /** 没有当前指纹下的译文，也还没请求：只显示原文；进入视口（对照模式）时请求。 */
    data object Pending : ParagraphTranslation

    /** 已请求、等待结果：显示原文和"正在翻译"。 */
    data object Waiting : ParagraphTranslation

    /** 服务端拒绝翻译这一段（段落级 CONTENT_BLOCKED 或整批 422，backend-api.md 第 0 节）：显示原文，标注"无法翻译该段"。 */
    data object Blocked : ParagraphTranslation

    /** 服务不可用、流中断、用户取消等（backend-api.md 第 5 节）：显示原文，标注"暂时无法翻译"，可以重试。 */
    data object Unavailable : ParagraphTranslation

    /**
     * 当前指纹下的译文；必须经过 AiLabel 显示，带模型 ID、提示词版本和术语使用声明（[termUsage]）。
     * [suspectCount] 含客户端不认识的疑点种类（只计数展示，不丢）。
     */
    data class Ready(
        val text: String,
        val modelId: String,
        val promptVersion: String,
        val suspectCount: Int,
        val termUsage: List<TermUsage> = emptyList()
    ) : ParagraphTranslation {
        override fun toString(): String = "Ready(text=${redacted(text)}, modelId=$modelId, " +
            "promptVersion=$promptVersion, suspectCount=$suspectCount, termUsage=${redacted(termUsage)})"
    }
}

/** 段落里一处已绑定的术语：[start, end) 是 UTF-16 偏移、左闭右开（与 TermBinding 一致）。 */
data class TermSpan(val termId: String, val start: Int, val end: Int)

/**
 * [fingerprint] 是段落当前的 bindingFingerprint；未抽取术语时为 null（data-model.md 第 3 节）。
 * [page] 是段落所在页（术语卡的阅读出处）；[terms] 是已绑定的术语，界面上高亮、可点。
 */
data class ReaderParagraph(
    val segmentId: String,
    val text: String,
    val role: SegmentRole,
    val translation: ParagraphTranslation,
    val fingerprint: String? = null,
    val page: Int = 0,
    val terms: List<TermSpan> = emptyList()
) {
    override fun toString(): String = "ReaderParagraph(segmentId=$segmentId, text=${redacted(text)}, role=$role, " +
        "translation=$translation, fingerprint=$fingerprint, page=$page, terms=${redacted(terms)})"
}

/** 让界面把 [segmentId] 滚到视口顶部；[seq] 每次递增，同一锚点连续切换两次也会再滚一次。 */
data class ScrollRequest(val segmentId: String, val seq: Int)

data class ReaderState(
    val loading: Boolean = true,
    val title: String = "",
    val paragraphs: List<ReaderParagraph> = emptyList(),
    val mode: ReaderMode = ReaderMode.ORIGINAL,
    /** 视口顶部的段落；切换模式时以它为锚点。 */
    val anchorSegmentId: String? = null,
    val scrollRequest: ScrollRequest? = null,
    /** 打开文档时续跑的术语抽取；null 表示没有在跑、也没有失败（全部已抽取或已跑完）。 */
    val analysis: AnalysisStatus? = null,
    /** 翻译请求等了很久（超过 ReaderViewModel.SLOW_TRANSLATION_MILLIS）：显示等待提示和"取消"。 */
    val translationSlow: Boolean = false,
    /** 打开着的术语卡；null 表示没有打开。 */
    val termCard: TermCardState? = null
)

/** 术语抽取的进度、失败原因或已取消（data-model.md 第 6 节第 4 步：打开文档时续跑）。 */
sealed interface AnalysisStatus {
    /**
     * 已提交 [done] 批，共 [total] 批。[slow]：当前这批等了超过 ReaderViewModel.SLOW_ANALYSIS_MILLIS，
     * 显示等待提示和"取消"（一批抽取最长约 11 分钟）。
     */
    data class Running(val done: Int, val total: Int, val slow: Boolean = false) : AnalysisStatus

    data class Failed(val reason: AnalysisFailure) : AnalysisStatus

    /** 用户取消了抽取：已提交的批次保留，可以重试（只发还没抽取的段落）。 */
    data object Cancelled : AnalysisStatus
}

sealed interface ReaderIntent {
    data class SetMode(val mode: ReaderMode) : ReaderIntent

    /**
     * 界面上报视口：[topSegmentId] 是视口顶部的段落（切换模式时的锚点），[visibleSegmentIds] 是视口内的全部段落
     * （对照模式下按它请求翻译）。
     */
    data class ViewportChanged(val topSegmentId: String, val visibleSegmentIds: List<String> = listOf(topSegmentId)) :
        ReaderIntent

    /** 术语抽取失败或取消后重试；正在跑时忽略。 */
    data object RetryAnalysis : ReaderIntent

    /** 取消进行中的术语抽取；没有在跑时忽略。 */
    data object CancelAnalysis : ReaderIntent

    /** 重发"暂时无法翻译"的段落（"无法翻译该段"的不重发）。 */
    data object RetryTranslation : ReaderIntent

    /** 取消进行中的翻译请求；等待中的段落改为"暂时无法翻译"，可以重试。 */
    data object CancelTranslation : ReaderIntent

    /** 点了高亮的术语：弹出术语卡。 */
    data class OpenTerm(val termId: String) : ReaderIntent

    data object CloseTermCard : ReaderIntent

    /** 点术语卡上的出处：关掉卡片，把原句所在段落滚到视口顶部。 */
    data object JumpToTermSource : ReaderIntent
}

/** 测试与 UI 自动化用的节点标签。 */
object ReaderTags {
    const val LIST = "reader_list"
    const val MODE_ORIGINAL = "reader_mode_original"
    const val MODE_BILINGUAL = "reader_mode_bilingual"
    const val ANALYSIS_RETRY = "reader_analysis_retry"
    const val ANALYSIS_CANCEL = "reader_analysis_cancel"
    const val TRANSLATION_RETRY = "reader_translation_retry"
    const val TRANSLATION_CANCEL = "reader_translation_cancel"
}
