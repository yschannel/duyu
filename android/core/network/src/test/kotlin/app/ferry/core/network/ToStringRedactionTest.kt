package app.ferry.core.network

import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.stream.NdjsonStreamReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 结构性检查（Codex 第 2 轮：逐字段脱敏会漏嵌套字段，改为按白名单输出）：
 * 把黄金样例里每个不在白名单里的字符串值换成**等长**的另一串字符，再解码、比较 toString。
 * 两次 toString 必须逐字相同——只打印长度时才成立。比"toString 里不含原值"更严：
 * 短值（如 `ds`）可能碰巧出现在别处，只打印了前几个字符也查不出来；等长替换两种情况都能查到（T-14 / T-15 转入用例）。
 */
class ToStringRedactionTest {
    /**
     * 允许原样打印的字段：客户端或服务端生成的标识、契约里的封闭枚举码、模型元数据。
     * `subject_tag` 不在其中：它是词库或模型给的自由字符串（T-14），按诊断规则只给长度。
     */
    private val printable = setOf(
        "id", "segment_id", "term_id", "type", "role", "authority", "kind", "code",
        "subject", "target_lang", "model_id", "prompt_version"
    )

    private fun substitute(element: JsonElement, key: String? = null): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (k, v) -> substitute(v, k) })
        is JsonArray -> JsonArray(element.map { substitute(it, key) })
        is JsonPrimitive -> if (element.isString && key !in printable) {
            JsonPrimitive(sameLengthOther(element.content))
        } else {
            element
        }
    }

    private fun assertRenderedByLengthOnly(fixtureLines: List<String>, render: (List<String>) -> String) {
        val original = fixtureLines.map { Json.parseToJsonElement(it).toString() }
        val swapped = original.map { substitute(Json.parseToJsonElement(it)).toString() }
        assertNotEquals("样例里应当有需要脱敏的字符串", original, swapped)
        assertEquals(render(original), render(swapped))
    }

    private fun oneLine(path: String) = listOf(Json.parseToJsonElement(ApiFixtures.read(path)).toString())

    @Test
    fun `抽取请求的 toString 不展开任何内容字段`() {
        assertRenderedByLengthOnly(oneLine("terms-extract/request.json")) { (json) ->
            FerryJson.decodeFromString(ExtractRequest.serializer(), json).toString()
        }
    }

    @Test
    fun `抽取响应和成功结果的 toString 不展开术语、释义、subject_tag 和出现位置的原文`() {
        assertRenderedByLengthOnly(oneLine("terms-extract/response.json")) { (json) ->
            val response = FerryJson.decodeFromString(ExtractResponse.serializer(), json)
            response.toString() + ApiResult.Success(response).toString()
        }
    }

    @Test
    fun `翻译请求的 toString 不展开原文和绑定`() {
        assertRenderedByLengthOnly(oneLine("translate/request.json")) { (json) ->
            FerryJson.decodeFromString(TranslateRequest.serializer(), json).toString()
        }
    }

    @Test
    fun `翻译事件的 toString 不展开译文、术语用法和疑点说明`() {
        for (path in listOf("translate/stream.ndjson", "translate/stream-with-flags.ndjson")) {
            val lines = ApiFixtures.read(path).lines().filter { it.isNotBlank() }
            assertRenderedByLengthOnly(lines) { ndjson ->
                NdjsonStreamReader.readAll(Buffer().writeUtf8(ndjson.joinToString("\n"))).toString()
            }
        }
    }

    @Test
    fun `错误响应的 message 不进 toString`() {
        assertRenderedByLengthOnly(oneLine("errors/bad-request.json")) { (json) ->
            ApiResult.Failure(ErrorMapping.fromResponse(400, json, retryAfterSeconds = null)).toString()
        }
    }

    companion object {
        /** 等长（UTF-16 码元数相同）、每个位置都不同的替换串。 */
        fun sameLengthOther(text: String): String = text.map { if (it == 'x') 'y' else 'x' }.joinToString("")
    }
}
