package app.ferry.importer

import app.ferry.core.model.Authority
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.network.model.ContractCodes
import app.ferry.core.network.model.CourseContextDto
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.ExtractSegmentDto
import app.ferry.core.network.model.ExtractedTermDto
import app.ferry.core.network.model.OccurrenceDto
import app.ferry.core.network.model.SenseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** DTO 的字符串与 core/model 枚举互转（T-15 转入用例）：只认契约里的写法（枚举名，区分大小写），其余一律不猜。 */
class ExtractionMappingTest {
    @Test
    fun authorityAcceptsOnlyExactEnumNames() {
        val cases = mapOf(
            "STANDARD" to Authority.STANDARD,
            "MODEL" to Authority.MODEL,
            "COURSE" to Authority.COURSE,
            "PERSONAL" to Authority.PERSONAL,
            "standard" to null,
            " MODEL" to null,
            "MODEL " to null,
            "" to null,
            "SEED" to null
        )
        for ((wire, expected) in cases) assertEquals("'$wire'", expected, parseAuthority(wire))
    }

    @Test
    fun suspectKindRoundTripsEveryEnumAndRejectsUnknown() {
        for (kind in SuspectKind.entries) assertEquals(kind, parseSuspectKind(kind.name))
        for (unknown in listOf("NEW_KIND_FROM_SERVER", "low_confidence_term", "", "TERM_MISMATCH\n")) {
            assertNull("'$unknown'", parseSuspectKind(unknown))
        }
    }

    @Test
    fun roleIsSentAsEnumName() {
        // 后端按枚举名识别 CODE、FORMULA 段并跳过（T-14）
        for (role in SegmentRole.entries) assertEquals(role.name, role.toWire())
        assertEquals(SegmentRole.entries.size, SegmentRole.entries.map { it.toWire() }.toSet().size)
    }

    @Test
    fun courseContextUsesEmptyStringsForMissingTextbook() {
        val course = CourseSpace("c1", "数据结构", Subject.CS, null, emptyList(), 0, 0L)
        assertEquals(CourseContextDto("数据结构", "CS", "", emptyList()), course.toContextDto())
        val full = course.copy(textbook = "Book", syllabusKeywords = listOf("堆", "树"))
        assertEquals(CourseContextDto("数据结构", "CS", "Book", listOf("堆", "树")), full.toContextDto())
    }

    @Test
    fun segmentIsSentWithIdTextAndRole() {
        val segment = Segment("s1", "d1", 0, "ch1/p1", SegmentRole.DEFINITION, "A heap is…", 1, null, null)
        assertEquals(ExtractSegmentDto("s1", "A heap is…", "DEFINITION"), segment.toExtractDto())
    }

    @Test
    fun responseBecomesBatchForTheRequestedSegments() {
        val response = ExtractResponse(
            terms = listOf(
                ExtractedTermDto(
                    lemma = "binary heap",
                    occurrences = listOf(OccurrenceDto("s1", 2, 13, "binary heap")),
                    senses = listOf(
                        SenseDto("ds", "二叉堆", "完全二叉树", "STANDARD"),
                        SenseDto("ds", "二元堆", "", "MODEL")
                    ),
                    chosenSenseIndex = 0,
                    confidence = 0.93
                )
            ),
            modelId = "deepseek-x",
            promptVersion = "extract.v1"
        )

        val batch = response.toBatch("c1", listOf("s1", "s2"))

        val expected = TermExtractionBatch(
            courseId = "c1",
            segmentIds = listOf("s1", "s2"),
            terms = listOf(
                ExtractedTerm(
                    lemma = "binary heap",
                    occurrences = listOf(TermOccurrence("s1", 2, 13, "binary heap")),
                    senses = listOf(
                        ExtractedSense("ds", "二叉堆", "完全二叉树", Authority.STANDARD),
                        ExtractedSense("ds", "二元堆", "", Authority.MODEL)
                    ),
                    chosenSenseIndex = 0,
                    confidence = 0.93f
                )
            )
        )
        assertEquals(expected, batch)
    }

    @Test
    fun responseWithUnknownAuthorityIsRejectedAsAWhole() {
        // 不丢掉这条术语、也不猜成 MODEL：整批按契约外响应处理，段落保持未抽取，可重试
        val response = ExtractResponse(
            terms = listOf(
                ExtractedTermDto(
                    "heap",
                    listOf(OccurrenceDto("s1", 0, 4, "heap")),
                    listOf(SenseDto("ds", "堆", "", "SEED")),
                    0,
                    0.9
                )
            ),
            modelId = "m",
            promptVersion = "extract.v1"
        )
        assertNull(response.toBatch("c1", listOf("s1")))
    }

    @Test
    fun emptyResponseStillMarksTheBatch() {
        val batch = ExtractResponse(emptyList(), "m", "extract.v1").toBatch("c1", listOf("s1", "s2"))
        assertEquals(TermExtractionBatch("c1", listOf("s1", "s2"), emptyList()), batch)
    }

    /** core/network 不依赖 core/model，toString 用的契约码表在这里与枚举对齐（T-15a 审查）。 */
    @Test
    fun contractCodesMatchModelEnums() {
        assertEquals(Authority.entries.map { it.name }.toSet(), ContractCodes.AUTHORITIES)
        assertEquals(SuspectKind.entries.map { it.name }.toSet(), ContractCodes.SUSPECT_KINDS)
    }
}
