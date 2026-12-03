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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 结构性检查（Codex 第 2 轮：逐字段脱敏会漏嵌套字段，同类问题第二次出现，改为按白名单输出）：
 * 遍历黄金样例的 JSON 树，凡是不在白名单里的字符串值（原文、译文、术语、释义、课程信息……），
 * 都不得出现在任何模型或事件的 toString 里。以后新增字段忘了脱敏，这里会直接失败。
 */
class ToStringRedactionTest {
    /** 允许原样打印的字段：标识、枚举码、模型元数据。其余字符串一律视为可能含用户内容。 */
    private val printable = setOf(
        "id", "segment_id", "term_id", "type", "role", "authority", "kind", "code",
        "subject", "subject_tag", "target_lang", "model_id", "prompt_version"
    )

    private fun sensitiveStrings(element: JsonElement, key: String? = null): List<String> = when (element) {
        is JsonObject -> element.entries.flatMap { (k, v) -> sensitiveStrings(v, k) }
        is JsonArray -> element.flatMap { sensitiveStrings(it, key) }
        is JsonPrimitive -> if (element.isString && key !in printable) listOf(element.content) else emptyList()
    }

    private fun assertNoneRendered(fixture: String, rendered: String) {
        val values = fixture.lines().filter { it.isNotBlank() }
            .flatMap { sensitiveStrings(Json.parseToJsonElement(it)) }
        check(values.isNotEmpty())
        val leaked = values.filter { rendered.contains(it) }
        assertTrue("toString 里出现了用户内容：$leaked\n$rendered", leaked.isEmpty())
    }

    private fun oneLine(path: String) = Json.parseToJsonElement(ApiFixtures.read(path)).toString()

    @Test
    fun `抽取请求的 toString 不展开任何内容字段`() {
        val fixture = oneLine("terms-extract/request.json")
        assertNoneRendered(fixture, FerryJson.decodeFromString(ExtractRequest.serializer(), fixture).toString())
    }

    @Test
    fun `抽取响应和成功结果的 toString 不展开术语、释义和出现位置的原文`() {
        val fixture = oneLine("terms-extract/response.json")
        val response = FerryJson.decodeFromString(ExtractResponse.serializer(), fixture)
        assertNoneRendered(fixture, response.toString())
        assertNoneRendered(fixture, ApiResult.Success(response).toString())
    }

    @Test
    fun `翻译请求的 toString 不展开原文和绑定`() {
        val fixture = oneLine("translate/request.json")
        assertNoneRendered(fixture, FerryJson.decodeFromString(TranslateRequest.serializer(), fixture).toString())
    }

    @Test
    fun `翻译事件的 toString 不展开译文、术语用法和疑点说明`() {
        for (path in listOf("translate/stream.ndjson", "translate/stream-with-flags.ndjson")) {
            val fixture = ApiFixtures.read(path)
            val events = NdjsonStreamReader.readAll(Buffer().writeUtf8(fixture))
            assertNoneRendered(fixture, events.toString())
        }
    }
}
