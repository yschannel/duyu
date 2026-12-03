package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.translateRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 对本地起的 mock 后端手动联调（T-12 验收）。默认跳过；设置两个环境变量后运行：
 *
 * - `FERRY_SMOKE_BASE_URL`：如 `http://127.0.0.1:8000/v1/`
 * - `FERRY_SMOKE_TOKEN`：后端 `DUYU_BETA_TOKENS` 里的一个测试令牌（只放环境变量，不写进任何文件）
 *
 * 命令见 PR 描述；用 `--rerun` 避免 Gradle 认为测试已是最新而跳过。
 */
class MockBackendSmokeTest {
    private val baseUrl: String? = System.getenv("FERRY_SMOKE_BASE_URL")
    private val token: String? = System.getenv("FERRY_SMOKE_TOKEN")

    private fun client(): FerryApiClient {
        assumeTrue("未设置 FERRY_SMOKE_BASE_URL / FERRY_SMOKE_TOKEN，跳过联调", baseUrl != null && token != null)
        return FerryApiClient(baseUrl!!.toHttpUrl(), tokenProvider = { token })
    }

    @Test
    fun `mock 后端：translate 返回与样例一致的事件序列`() = runBlocking {
        val events = client().translate(translateRequest()).toList()
        events.forEach { println("translate 事件：${summarize(it)}") }

        val expected = NdjsonStreamReader.readAll(Buffer().writeUtf8(ApiFixtures.read("translate/stream.ndjson")))
        assertEquals(expected, events)
    }

    @Test
    fun `mock 后端：terms extract 返回与样例一致的响应`() = runBlocking {
        val result = client().extractTerms(extractRequest())
        println("terms/extract 结果：${(result as? ApiResult.Success)?.value?.terms?.map { it.lemma } ?: result}")

        assertTrue(result is ApiResult.Success)
        assertEquals(
            FerryJson.decodeFromString(
                ExtractResponse.serializer(),
                ApiFixtures.read("terms-extract/response.json")
            ),
            (result as ApiResult.Success).value
        )
    }

    @Test
    fun `mock 后端：错误令牌得到 Unauthorized`() = runBlocking {
        client()
        val wrong = FerryApiClient(baseUrl!!.toHttpUrl(), tokenProvider = { "not-a-valid-token" })

        assertEquals(ApiResult.Failure(ApiFailure.Unauthorized), wrong.extractTerms(extractRequest()))
    }

    private fun summarize(event: TranslateEvent): String = when (event) {
        is TranslateEvent.Segment -> "Segment(${event.result.segmentId}, model=${event.result.modelId})"
        else -> event.toString()
    }
}
