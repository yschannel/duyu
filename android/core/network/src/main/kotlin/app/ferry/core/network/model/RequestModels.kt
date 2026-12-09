package app.ferry.core.network.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** UTF-16 码元偏移（左闭右开）与非负计数：只接受 JSON 整数写法（backend-api.md 第 0 节，ADR-0003 D5）。 */
typealias StrictInt =
    @Serializable(with = StrictNonNegativeIntSerializer::class)
    Int

/**
 * 请求模型，字段与 `docs/api/backend-api.md` 第 0、2、3 节一一对应（JSON 用 snake_case）。
 * `role`、`authority`、`subject` 用字符串：网络层只负责传输，与 `core/model` 枚举的转换由上层（T-15）做。
 */
@Serializable
data class CourseContextDto(
    @SerialName("course_name") val courseName: String,
    val subject: String,
    val textbook: String,
    @SerialName("syllabus_keywords") val syllabusKeywords: List<String>
) {
    // 课程名、教材名、大纲关键词由用户填写，同样不打印（toString 规则见 Redaction.kt）
    override fun toString(): String = "CourseContextDto(courseName=${redacted(courseName)}, subject=$subject, " +
        "textbook=${redacted(textbook)}, syllabusKeywords=${redacted(syllabusKeywords)})"
}

@Serializable
data class ExtractSegmentDto(val id: String, val text: String, val role: String) {
    override fun toString(): String = "ExtractSegmentDto(id=$id, text=${redacted(text)}, role=$role)"
}

@Serializable
data class ExtractRequest(val course: CourseContextDto, val segments: List<ExtractSegmentDto>)

@Serializable
data class BindingDto(
    @SerialName("term_id") val termId: String,
    val source: String,
    val start: StrictInt,
    val end: StrictInt,
    val translation: String,
    val authority: String,
    val confidence: Double
) {
    // source 是原文片段，术语覆盖整段（如短标题）时就是整段原文
    override fun toString(): String = "BindingDto(termId=$termId, source=${redacted(source)}, start=$start, " +
        "end=$end, translation=${redacted(translation)}, " +
        "authority=${contractCode(authority, ContractCodes.AUTHORITIES)}, confidence=$confidence)"
}

@Serializable
data class TranslateSegmentDto(val id: String, val text: String, val role: String, val bindings: List<BindingDto>) {
    override fun toString(): String =
        "TranslateSegmentDto(id=$id, text=${redacted(text)}, role=$role, bindings=$bindings)"
}

@Serializable
data class TranslateRequest(
    val course: CourseContextDto,
    @SerialName("target_lang") val targetLang: String,
    val segments: List<TranslateSegmentDto>
)
