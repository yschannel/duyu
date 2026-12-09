package app.ferry.core.network.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 响应模型。含原文、译文、术语、释义的字段在 toString 里只给长度，规则见 Redaction.kt。
 *
 * `/v1/terms/extract` 的响应（backend-api.md 第 2 节）。
 */
@Serializable
data class ExtractResponse(
    val terms: List<ExtractedTermDto>,
    @SerialName("model_id") val modelId: String,
    @SerialName("prompt_version") val promptVersion: String
)

@Serializable
data class ExtractedTermDto(
    val lemma: String,
    val occurrences: List<OccurrenceDto>,
    val senses: List<SenseDto>,
    @SerialName("chosen_sense_index") val chosenSenseIndex: StrictInt,
    val confidence: Double
) {
    override fun toString(): String = "ExtractedTermDto(lemma=${redacted(lemma)}, occurrences=$occurrences, " +
        "senses=$senses, chosenSenseIndex=$chosenSenseIndex, confidence=$confidence)"
}

@Serializable
data class OccurrenceDto(
    @SerialName("segment_id") val segmentId: String,
    val start: StrictInt,
    val end: StrictInt,
    val surface: String
) {
    override fun toString(): String =
        "OccurrenceDto(segmentId=$segmentId, start=$start, end=$end, surface=${redacted(surface)})"
}

@Serializable
data class SenseDto(
    @SerialName("subject_tag") val subjectTag: String,
    val translation: String,
    val gloss: String,
    val authority: String
) {
    // subject_tag 是词库或模型给的自由字符串（T-14），按诊断规则只给长度
    override fun toString(): String = "SenseDto(subjectTag=${redacted(subjectTag)}, " +
        "translation=${redacted(translation)}, " +
        "gloss=${redacted(gloss)}, authority=${contractCode(authority, ContractCodes.AUTHORITIES)})"
}

/** NDJSON 流里 `type = "segment"` 的一行（backend-api.md 第 3 节）。 */
@Serializable
data class SegmentResultDto(
    @SerialName("segment_id") val segmentId: String,
    val text: String,
    @SerialName("term_usage") val termUsage: List<TermUsageDto>,
    val flags: List<SuspectFlagDto>,
    val confidence: Double,
    @SerialName("model_id") val modelId: String,
    @SerialName("prompt_version") val promptVersion: String
) {
    override fun toString(): String = "SegmentResultDto(segmentId=$segmentId, text=${redacted(text)}, " +
        "termUsage=$termUsage, flags=$flags, confidence=$confidence, modelId=$modelId, promptVersion=$promptVersion)"
}

@Serializable
data class TermUsageDto(
    @SerialName("term_id") val termId: String,
    val source: String,
    @SerialName("used_translation") val usedTranslation: String,
    val matched: Boolean
) {
    override fun toString(): String = "TermUsageDto(termId=$termId, source=${redacted(source)}, " +
        "usedTranslation=${redacted(usedTranslation)}, matched=$matched)"
}

/** 疑点：`kind` 用字符串，服务端以后新增的种类也能原样交给界面展示。 */
@Serializable
data class SuspectFlagDto(
    val kind: String,
    @SerialName("source_start") val sourceStart: StrictInt,
    @SerialName("source_end") val sourceEnd: StrictInt,
    @SerialName("target_start") val targetStart: StrictInt?,
    @SerialName("target_end") val targetEnd: StrictInt?,
    val detail: String,
    val alternatives: List<String>
) {
    override fun toString(): String = "SuspectFlagDto(kind=${contractCode(kind, ContractCodes.SUSPECT_KINDS)}, " +
        "sourceStart=$sourceStart, sourceEnd=$sourceEnd, " +
        "targetStart=$targetStart, targetEnd=$targetEnd, detail=${redacted(detail)}, " +
        "alternatives=${redacted(alternatives)})"
}

@Serializable
data class SegmentErrorDto(@SerialName("segment_id") val segmentId: String, val code: String) {
    override fun toString(): String =
        "SegmentErrorDto(segmentId=$segmentId, code=${contractCode(code, ContractCodes.ERROR_CODES)})"
}

@Serializable
data class DoneDto(val usage: UsageDto, @SerialName("cached_segments") val cachedSegments: StrictInt)

@Serializable
data class UsageDto(
    @SerialName("input_tokens") val inputTokens: StrictInt,
    @SerialName("output_tokens") val outputTokens: StrictInt
)

/** 非流式错误响应体：`{"error": {"code": ..., "message": ...}}`。 */
@Serializable
data class ApiErrorBody(val error: ApiErrorDetail)

@Serializable
data class ApiErrorDetail(val code: String, val message: String) {
    override fun toString(): String =
        "ApiErrorDetail(code=${contractCode(code, ContractCodes.ERROR_CODES)}, message=${redacted(message)})"
}
