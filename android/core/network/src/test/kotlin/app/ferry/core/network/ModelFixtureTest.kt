package app.ferry.core.network

import app.ferry.core.network.model.ApiErrorBody
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.TranslateRequest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** 请求、响应模型与黄金样例逐字段对应：解码再编码后与样例的 JSON 树完全一致（不多不少一个字段）。 */
class ModelFixtureTest {
    private fun <T> assertRoundTrip(serializer: KSerializer<T>, fixture: String) {
        val original = ApiFixtures.read(fixture)
        val decoded = FerryJson.decodeFromString(serializer, original)
        val reEncoded = FerryJson.encodeToString(serializer, decoded)
        assertEquals(fixture, Json.parseToJsonElement(original), Json.parseToJsonElement(reEncoded))
    }

    @Test
    fun `抽取请求与样例一致`() = assertRoundTrip(ExtractRequest.serializer(), "terms-extract/request.json")

    @Test
    fun `抽取响应与样例一致`() = assertRoundTrip(ExtractResponse.serializer(), "terms-extract/response.json")

    @Test
    fun `翻译请求与样例一致`() = assertRoundTrip(TranslateRequest.serializer(), "translate/request.json")

    @Test
    fun `五个错误响应体与样例一致`() {
        for (name in listOf("bad-request", "unauthorized", "rate-limited", "content-blocked", "upstream-unavailable")) {
            assertRoundTrip(ApiErrorBody.serializer(), "errors/$name.json")
        }
    }

    @Test
    fun `抽取响应的补充平面字符偏移按 UTF-16 码元原样保留`() {
        val response = FerryJson.decodeFromString<ExtractResponse>(ApiFixtures.read("terms-extract/response.json"))
        val text = "For each node 𝑥 in a binary heap, the key of 𝑥 is at most the keys of its children."

        val key = response.terms.single { it.lemma == "key" }.occurrences.single()
        assertEquals("key", text.substring(key.start, key.end))
        assertEquals(0.55, response.terms.single { it.lemma == "key" }.confidence, 0.0)
    }
}
