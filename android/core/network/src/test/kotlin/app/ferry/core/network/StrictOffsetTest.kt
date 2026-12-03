package app.ferry.core.network

import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.SuspectFlagDto
import app.ferry.core.network.model.TranslateRequest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 偏移只接受 JSON 整数写法（第 1 周转入 T-12 的用例；服务端同样 strict）。 */
class StrictOffsetTest {
    private val flagTemplate =
        """{"kind":"TERM_MISMATCH","source_start":%s,"source_end":42,"target_start":null,""" +
            """"target_end":null,"detail":"d","alternatives":[]}"""

    private fun decodeFlag(start: String) = FerryJson.decodeFromString<SuspectFlagDto>(flagTemplate.format(start))

    @Test
    fun `整数偏移照常解析`() {
        assertEquals(39, decodeFlag("39").sourceStart)
        assertEquals(0, decodeFlag("0").sourceStart)
    }

    @Test
    fun `非整数写法一律解析失败`() {
        val rejected = listOf("1.0", "39.0", "1e1", "1.5", "\"39\"", "-1", "true", "2147483648", "{}")
        for (literal in rejected) {
            val error = runCatching { decodeFlag(literal) }.exceptionOrNull()
            assertTrue("偏移写成 $literal 时应当解析失败，实际：$error", error is SerializationException)
        }
    }

    @Test
    fun `抽取响应里的出现位置偏移写成 1_0 时整份响应解析失败`() {
        val json = ApiFixtures.read("terms-extract/response.json").replace("\"start\": 2,", "\"start\": 2.0,")
        check(json.contains("2.0")) { "样例变了，替换没有生效" }

        assertDecodeFails { FerryJson.decodeFromString<ExtractResponse>(json) }
    }

    @Test
    fun `翻译请求里的绑定偏移写成 1_0 时解析失败`() {
        val json = ApiFixtures.read("translate/request.json").replace("\"start\": 2,", "\"start\": 2.0,")
        check(json.contains("2.0")) { "样例变了，替换没有生效" }

        assertDecodeFails { FerryJson.decodeFromString<TranslateRequest>(json) }
    }

    private fun assertDecodeFails(block: () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("应当解析失败，实际：$error", error is SerializationException)
    }
}
