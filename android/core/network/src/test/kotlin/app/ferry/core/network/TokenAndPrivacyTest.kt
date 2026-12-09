package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.ok
import app.ferry.core.network.ApiErrorHandlingTest.Companion.translateRequest
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Codex 第 1 轮的两条阻塞：令牌不随重定向发往别的源；令牌和用户原文不出现在异常消息与 toString 里。 */
class TokenAndPrivacyTest {
    private lateinit var api: MockWebServer
    private lateinit var elsewhere: MockWebServer
    private var token: String? = "token-from-provider"

    @Before
    fun setUp() {
        api = MockWebServer().apply { start() }
        elsewhere = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        api.close()
        elsewhere.close()
    }

    private fun client(httpClient: OkHttpClient = OkHttpClient()) =
        FerryApiClient(baseUrl = api.url("/v1/"), tokenProvider = { token }, httpClient = httpClient)

    private fun redirectTo(code: Int, path: String) {
        api.enqueue(MockResponse.Builder().code(code).addHeader("Location", elsewhere.url(path).toString()).build())
        elsewhere.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))
    }

    @Test
    fun `任何重定向都不跟随，令牌和正文不会发往另一个源`() = runTest {
        // 注入的客户端即使开着跟随重定向，也不能把令牌带走
        val permissive = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true).build()
        for (code in listOf(301, 302, 303, 307, 308)) {
            redirectTo(code, "/v1/terms/extract")

            val result = client(permissive).extractTerms(extractRequest())

            assertEquals("$code", ApiResult.Failure(ApiFailure.Unexpected(httpStatus = code, code = null)), result)
        }
        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun `翻译流遇到重定向同样不跟随`() = runTest {
        redirectTo(307, "/v1/translate")

        val events = client().translate(translateRequest()).toList()

        assertEquals(listOf(TranslateEvent.Failed(ApiFailure.Unexpected(307, null))), events)
        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun `令牌含换行或非 ASCII 等非法字符时不发请求、不抛异常，异常消息里也不会出现令牌`() = runTest {
        for (bad in listOf("secret-a\nInjected: 1", "secret-b\r", "secret c", "令牌secret-d", "secret-e\u0000")) {
            token = bad

            val extract = runCatching { client().extractTerms(extractRequest()) }
            val translate = runCatching { client().translate(translateRequest()).toList() }

            assertEquals(bad, Result.success(ApiResult.Failure(ApiFailure.Unauthorized)), extract)
            assertEquals(bad, Result.success(listOf(TranslateEvent.Failed(ApiFailure.Unauthorized))), translate)
        }
        assertEquals(0, api.requestCount)
    }

    /**
     * 固定令牌的字符格式（T-15 转入用例）：客户端接受、并原样发出全部可见 ASCII（`!`..`~`）；
     * 服务端 `DUYU_BETA_TOKENS` 用逗号分隔，所以分发的令牌里不放逗号——客户端不额外拦，只把格式写死在这里。
     */
    @Test
    fun `令牌格式是可见 ASCII，全部 94 个字符都原样发出`() = runTest {
        val all = ('!'..'~').joinToString("")
        check(all.length == 94)
        token = all
        api.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        client().extractTerms(extractRequest())

        assertEquals(all, api.takeRequest().headers[FerryApiClient.TOKEN_HEADER])
    }

    @Test
    fun `429 退避后重试时重新向提供者取令牌`() = runTest {
        var calls = 0
        val rotating = FerryApiClient(api.url("/v1/"), tokenProvider = { "token-${++calls}" })
        api.enqueue(
            MockResponse.Builder().code(429).addHeader("Retry-After", "1")
                .body(ApiFixtures.read("errors/rate-limited.json")).build()
        )
        api.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        rotating.extractTerms(extractRequest())

        assertEquals("token-1", api.takeRequest().headers[FerryApiClient.TOKEN_HEADER])
        assertEquals("token-2", api.takeRequest().headers[FerryApiClient.TOKEN_HEADER])
    }

    @Test
    fun `429 退避期间令牌被清空时不再重试，返回 Unauthorized`() = runTest {
        var calls = 0
        val revoked = FerryApiClient(api.url("/v1/"), tokenProvider = { if (++calls == 1) "token-1" else null })
        api.enqueue(
            MockResponse.Builder().code(429).addHeader("Retry-After", "1")
                .body(ApiFixtures.read("errors/rate-limited.json")).build()
        )

        assertEquals(ApiResult.Failure(ApiFailure.Unauthorized), revoked.extractTerms(extractRequest()))
        assertEquals(1, api.requestCount)
    }

    @Test
    fun `请求模型的 toString 不展开段落原文`() {
        val extract = extractRequest()
        val translate = translateRequest()
        val texts = extract.segments.map { it.text } + translate.segments.map { it.text }

        for (rendered in listOf(extract.toString(), translate.toString())) {
            for (text in texts) assertFalse(rendered, rendered.contains(text))
        }
        // 只改 toString，不影响相等性：解码两次仍相等
        assertEquals(extractRequest(), extract)
    }

    @Test
    fun `翻译事件的 toString 不展开译文`() {
        val events = NdjsonStreamReader.readAll(Buffer().writeUtf8(ApiFixtures.read("translate/stream.ndjson")))
        val segments = events.filterIsInstance<TranslateEvent.Segment>()

        for (event in segments) {
            assertFalse(event.toString(), event.toString().contains(event.result.text))
            assertFalse(event.toString(), event.toString().contains("binary heap is"))
        }
        assertEquals(2, segments.size)
    }
}
