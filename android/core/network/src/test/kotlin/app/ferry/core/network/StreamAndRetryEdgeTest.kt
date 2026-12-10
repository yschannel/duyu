package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.ok
import app.ferry.core.network.ApiErrorHandlingTest.Companion.translateRequest
import app.ferry.core.network.StreamFixtureParsingTest.Companion.DONE_LINE
import app.ferry.core.network.stream.TranslateEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 经真实 HTTP 的流式与重试边界（T-15c）：done 之后迟到的段落、2xx 读正文中断、429 重试时断开、退避期间令牌轮换。
 * 解析器层面的半行、空行行号见 [StreamFailureTest]。
 */
class StreamAndRetryEdgeTest {
    private lateinit var server: MockWebServer
    private val fixtureLines = ApiFixtures.read("translate/stream.ndjson").lines().filter { it.isNotBlank() }

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.close()

    private fun client(token: () -> String? = { "token" }) =
        FerryApiClient(baseUrl = server.url("/v1/"), tokenProvider = token, retryPolicy = RetryPolicy(maxRetries = 2))

    /** 第一次收到 429 时完成：拦截器在 execute 返回之前运行，客户端此后才去退避，退避之后才再取令牌。 */
    private val first429 = CompletableDeferred<Unit>()

    private fun signalingClient(token: () -> String?) = FerryApiClient(
        baseUrl = server.url("/v1/"),
        tokenProvider = token,
        httpClient = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request()).also { if (it.code == HTTP_TOO_MANY) first429.complete(Unit) }
        }.build(),
        retryPolicy = RetryPolicy(maxRetries = 2)
    )

    private fun rateLimited() = MockResponse.Builder().code(429).addHeader("Retry-After", "1")
        .addHeader("Content-Type", "application/json")
        .body(ApiFixtures.read("errors/rate-limited.json")).build()

    @Test
    fun `done 之后迟到的段落照常给出，Done 仍在最后且只有一个`() = runTest {
        val body = listOf(fixtureLines[0], DONE_LINE, fixtureLines[1]).joinToString("\n", postfix = "\n")
        server.enqueue(ok(body, "application/x-ndjson"))

        val events = client().translate(translateRequest()).toList()

        assertEquals(3, events.size)
        assertTrue(events[0] is TranslateEvent.Segment)
        assertTrue(events[1] is TranslateEvent.Segment)
        assertTrue(events[2] is TranslateEvent.Done)
    }

    @Test
    fun `翻译流读到一半连接断开：已到的段落照常给出，以 Interrupted 结束`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/x-ndjson")
                .body(fixtureLines.joinToString("\n", postfix = "\n"))
                .onResponseBody(SocketEffect.ShutdownConnection)
                .build()
        )

        val events = client().translate(translateRequest()).toList()

        assertTrue("断开前的段落应已给出：$events", events.first() is TranslateEvent.Segment)
        assertTrue("应以 Interrupted 结束：$events", events.last() is TranslateEvent.Interrupted)
        assertEquals(1, events.count { it.isTerminal() })
    }

    @Test
    fun `抽取正文读到一半连接断开：给出 Network 失败`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body(ApiFixtures.read("terms-extract/response.json"))
                .onResponseBody(SocketEffect.ShutdownConnection)
                .build()
        )

        val result = client().extractTerms(extractRequest())

        assertTrue("$result", (result as ApiResult.Failure).failure is ApiFailure.Network)
    }

    @Test
    fun `429 退避后重试时连接断开：给出 Network 失败，不再按限流重试`() = runTest {
        server.enqueue(rateLimited())
        repeat(DISCONNECTS) {
            server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build())
        }

        val result = client().extractTerms(extractRequest())

        assertTrue("$result", (result as ApiResult.Failure).failure is ApiFailure.Network)
        // 断开不是 RateLimited，本层不再重试；OkHttp 自己对断开的连接可能再试一次，所以只要求没有用完全部断开响应以外的请求
        assertTrue(server.requestCount <= 1 + DISCONNECTS)
    }

    @Test
    fun `抽取：退避期间令牌轮换，之后的重试只带新令牌`() = runTest {
        var token = "token-old"
        server.enqueue(rateLimited())
        server.enqueue(rateLimited())
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))
        launch {
            first429.await()
            // 此刻第一次请求已收到 429、第二次还没发出：轮换确实落在退避期间（Codex 第 1 轮 P2-2）
            assertEquals(1, server.requestCount)
            token = "token-new"
        }

        val result = signalingClient { token }.extractTerms(extractRequest())

        assertTrue(result is ApiResult.Success)
        assertEquals(listOf("token-old", "token-new", "token-new"), sentTokens(3))
    }

    @Test
    fun `翻译：退避期间令牌轮换，之后的重试只带新令牌`() = runTest {
        var token = "token-old"
        server.enqueue(rateLimited())
        server.enqueue(rateLimited())
        server.enqueue(ok(fixtureLines.joinToString("\n", postfix = "\n"), "application/x-ndjson"))
        launch {
            first429.await()
            // 此刻第一次请求已收到 429、第二次还没发出：轮换确实落在退避期间（Codex 第 1 轮 P2-2）
            assertEquals(1, server.requestCount)
            token = "token-new"
        }

        val events = signalingClient { token }.translate(translateRequest()).toList()

        assertTrue(events.last() is TranslateEvent.Done)
        assertEquals(listOf("token-old", "token-new", "token-new"), sentTokens(3))
    }

    private fun sentTokens(count: Int): List<String?> =
        List(count) { server.takeRequest().headers[FerryApiClient.TOKEN_HEADER] }

    private fun TranslateEvent.isTerminal(): Boolean = this is TranslateEvent.Done ||
        this is TranslateEvent.MissingDone ||
        this is TranslateEvent.Interrupted ||
        this is TranslateEvent.Failed

    private companion object {
        const val DISCONNECTS = 3

        const val HTTP_TOO_MANY = 429
    }
}
