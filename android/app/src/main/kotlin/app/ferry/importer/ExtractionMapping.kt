package app.ferry.importer

import app.ferry.core.model.Authority
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.network.model.CourseContextDto
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.ExtractSegmentDto
import app.ferry.core.network.model.ExtractedTermDto

/*
 * core/network 的 DTO 用字符串（服务端将来新增的值也能原样接住），core/model 用枚举。
 * 两边在这里互转（T-15 转入用例）：只认契约里的写法——枚举名、区分大小写、不去空白；认不出时返回 null，不猜。
 */

private val AUTHORITIES = Authority.entries.associateBy { it.name }
private val SUSPECT_KINDS = SuspectKind.entries.associateBy { it.name }

fun parseAuthority(wire: String): Authority? = AUTHORITIES[wire]

/** 未知的 kind 返回 null；DTO 里仍保留原字符串，怎么展示由翻译那一层决定（T-15b）。 */
fun parseSuspectKind(wire: String): SuspectKind? = SUSPECT_KINDS[wire]

fun SegmentRole.toWire(): String = name

/** `CourseContext`（backend-api.md 第 0 节）：没填教材时发空串。 */
fun CourseSpace.toContextDto() = CourseContextDto(
    courseName = name,
    subject = subject.name,
    textbook = textbook.orEmpty(),
    syllabusKeywords = syllabusKeywords
)

fun Segment.toExtractDto() = ExtractSegmentDto(id = id, text = text, role = role.toWire())

/**
 * 一批抽取响应 → ExtractionWriter 的输入（backend-api.md 第 2 节）。任何一个义项的 authority 认不出就返回 null：
 * 整批按契约外响应处理、段落保持未抽取——不能丢掉这条术语（绑定会悄悄变少），也不能猜成 MODEL。
 * 偏移、surface 与原文是否一致由 ExtractionWriter 在事务里对照原文检查。
 */
fun ExtractResponse.toBatch(courseId: String, segmentIds: List<String>): TermExtractionBatch? {
    val mapped = terms.map { it.toModel() ?: return null }
    return TermExtractionBatch(courseId = courseId, segmentIds = segmentIds, terms = mapped)
}

private fun ExtractedTermDto.toModel(): ExtractedTerm? {
    val mappedSenses = senses.map { s ->
        ExtractedSense(s.subjectTag, s.translation, s.gloss, parseAuthority(s.authority) ?: return null)
    }
    return ExtractedTerm(
        lemma = lemma,
        occurrences = occurrences.map { TermOccurrence(it.segmentId, it.start, it.end, it.surface) },
        senses = mappedSenses,
        chosenSenseIndex = chosenSenseIndex,
        confidence = confidence.toFloat()
    )
}
