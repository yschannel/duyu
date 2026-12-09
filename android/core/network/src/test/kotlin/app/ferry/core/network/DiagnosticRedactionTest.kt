package app.ferry.core.network

import app.ferry.core.network.ToStringRedactionTest.Companion.sameLengthOther
import app.ferry.core.network.model.SenseDto
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `改 toString 不影响相等性和字段值`() {
        assertEquals(ApiFailure.BadRequest("m"), ApiFailure.BadRequest("m"))
        assertEquals("m", ApiFailure.BadRequest("m").message)
        assertEquals("ds", SenseDto("ds", "t", "g", "MODEL").subjectTag)
    }
}
