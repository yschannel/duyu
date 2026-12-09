package app.ferry.core.network

import app.ferry.core.network.ToStringRedactionTest.Companion.sameLengthOther
import app.ferry.core.network.model.ApiErrorBody
import app.ferry.core.network.model.ApiErrorDetail
import app.ferry.core.network.model.ContractCodes
import app.ferry.core.network.model.SegmentErrorDto
import app.ferry.core.network.model.SenseDto
import app.ferry.core.network.model.SuspectFlagDto
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 诊断规则（T-14 / T-15 转入用例）：服务端或模型给出的自由字符串——`subject_tag`、BadRequest 的 message、
 * 契约外事件的 type——在 toString 里只给长度。每个值都和"等长的另一串"比较，toString 必须逐字相同：
 * 短值（1–2 个字符）和"只打印了一部分"都能查出来。
 */
class DiagnosticRedactionTest {
    private val samples = listOf("a", "ds", "binary heap", "前缀 binary heap is a 后缀", "𝑥 ≤ y z")

    private fun assertLengthOnly(render: (String) -> String) {
        for (value in samples) {
            val other = sameLengthOther(value)
            assertEquals(value, render(value), render(other))
            assertFalse(value, render(value).contains(value) && value.length > 2)
        }
    }

    @Test
    fun `subject_tag 只给长度`() = assertLengthOnly { SenseDto(it, "二叉堆", "gloss", "STANDARD").toString() }

    @Test
    fun `BadRequest 的 message 只给长度`() = assertLengthOnly { ApiFailure.BadRequest(it).toString() }

    @Test
    fun `契约外事件的 type 只给长度`() = assertLengthOnly { TranslateEvent.Unknown(it, lineNumber = 3).toString() }

    @Test
    fun `流里读到契约外事件时，事件的 toString 不含该行的 type`() {
        val line = """{"type":"binary heap is a complete binary tree","segment_id":"s1"}"""
        val event = NdjsonStreamReader.decodeLine(line, lineNumber = 7)

        assertEquals(TranslateEvent.Unknown("binary heap is a complete binary tree", 7), event)
        assertFalse(event.toString(), event.toString().contains("binary"))
    }

    @Test
    fun `契约外的错误码只给长度`() = assertLengthOnly { ApiFailure.Unexpected(400, it).toString() }

    @Test
    fun `错误体的 code 和 message 都只给长度（code 不在契约里时）`() {
        assertLengthOnly { ApiErrorDetail(it, "invalid").toString() }
        assertLengthOnly { ApiErrorDetail("BAD_REQUEST", it).toString() }
        assertLengthOnly { ApiErrorBody(ApiErrorDetail(it, it)).toString() }
    }

    @Test
    fun `契约外的 authority 只给长度`() = assertLengthOnly { SenseDto("ds", "二叉堆", "g", it).toString() }

    @Test
    fun `契约外的疑点 kind 只给长度`() = assertLengthOnly { SuspectFlagDto(it, 0, 1, null, null, "d", emptyList()).toString() }

    @Test
    fun `契约外的段落错误码只给长度`() = assertLengthOnly { SegmentErrorDto("s1", it).toString() }

    @Test
    fun `录制失败时的错误信息不含服务端给的未知错误码`() {
        val failure = ErrorMapping.fromResponse(
            400,
            """{"error":{"code":"PRIVATE_SENTINEL","message":"invalid"}}""",
            null
        )

        assertEquals(ApiFailure.Unexpected(400, "PRIVATE_SENTINEL"), failure)
        assertFalse(failure.toString(), ApiResult.Failure(failure).toString().contains("PRIVATE_SENTINEL"))
    }

    @Test
    fun `契约里的码照常原样打印，便于诊断`() {
        val cases = listOf(
            ApiFailure.Unexpected(500, "UPSTREAM_UNAVAILABLE").toString() to "UPSTREAM_UNAVAILABLE",
            ApiFailure.Unexpected(502, null).toString() to "code=null",
            ApiErrorDetail("RATE_LIMITED", "m").toString() to "RATE_LIMITED",
            SenseDto("ds", "t", "g", "STANDARD").toString() to "STANDARD",
            SuspectFlagDto("NEGATION", 0, 1, null, null, "d", emptyList()).toString() to "NEGATION",
            SegmentErrorDto("s1", "CONTENT_BLOCKED").toString() to "CONTENT_BLOCKED"
        )
        for ((rendered, expected) in cases) assertTrue(rendered, rendered.contains(expected))
    }

    @Test
    fun `流里读到契约外的段落错误码时，事件的 toString 不含该码`() {
        val line = """{"type":"segment_error","segment_id":"s1","code":"PRIVATE_SENTINEL"}"""
        val event = NdjsonStreamReader.decodeLine(line, lineNumber = 1)

        assertEquals(TranslateEvent.SegmentError("s1", "PRIVATE_SENTINEL"), event)
        assertFalse(event.toString(), event.toString().contains("PRIVATE_SENTINEL"))
        assertTrue(TranslateEvent.SegmentError("s1", "CONTENT_BLOCKED").toString().contains("CONTENT_BLOCKED"))
    }

    @Test
    fun `错误映射表和脱敏码表是同一组错误码`() {
        assertEquals(ContractCodes.ERROR_CODES, ErrorMapping.contract.keys)
    }

    @Test
    fun `改 toString 不影响相等性和字段值`() {
        assertEquals(ApiFailure.BadRequest("m"), ApiFailure.BadRequest("m"))
        assertEquals("m", ApiFailure.BadRequest("m").message)
        assertEquals("ds", SenseDto("ds", "t", "g", "MODEL").subjectTag)
    }
}
