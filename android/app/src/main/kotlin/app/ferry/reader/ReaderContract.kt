package app.ferry.reader

import app.ferry.core.model.SegmentRole

/** 阅读模式。渐隐模式由 T-18 加入。 */
enum class ReaderMode { ORIGINAL, BILINGUAL }

/** 一个段落在对照模式下能显示什么（data-model.md 第 3 节）。 */
sealed interface ParagraphTranslation {
    /** 还没抽取术语（termsExtractedAt == null）：只显示原文，标注"正在分析术语"，不请求翻译。 */
    data object Analyzing : ParagraphTranslation

    /** 没有当前指纹下的译文：只显示原文。翻译请求由 T-12 接入。 */
    data object Pending : ParagraphTranslation

    /** 当前指纹下的译文；必须经过 AiLabel 显示，带模型 ID 和提示词版本。 */
    data class Ready(val text: String, val modelId: String, val promptVersion: String, val suspectCount: Int) :
        ParagraphTranslation
}

data class ReaderParagraph(
    val segmentId: String,
    val text: String,
    val role: SegmentRole,
    val translation: ParagraphTranslation
)

/** 让界面把 [segmentId] 滚到视口顶部；[seq] 每次递增，同一锚点连续切换两次也会再滚一次。 */
data class ScrollRequest(val segmentId: String, val seq: Int)

data class ReaderState(
    val loading: Boolean = true,
    val title: String = "",
    val paragraphs: List<ReaderParagraph> = emptyList(),
    val mode: ReaderMode = ReaderMode.ORIGINAL,
    /** 视口顶部的段落；切换模式时以它为锚点。 */
    val anchorSegmentId: String? = null,
    val scrollRequest: ScrollRequest? = null
)

sealed interface ReaderIntent {
    data class SetMode(val mode: ReaderMode) : ReaderIntent

    /** 界面上报视口顶部的段落（滚动停下或首个可见项变化时）。 */
    data class ViewportChanged(val topSegmentId: String) : ReaderIntent
}

/** 测试与 UI 自动化用的节点标签。 */
object ReaderTags {
    const val LIST = "reader_list"
    const val MODE_ORIGINAL = "reader_mode_original"
    const val MODE_BILINGUAL = "reader_mode_bilingual"
}
