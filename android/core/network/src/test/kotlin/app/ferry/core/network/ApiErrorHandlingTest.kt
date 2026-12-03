package app.ferry.core.network

import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.stream.TranslateEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 错误码分支：用 docs/api/fixtures/errors/ 的 5 个样例做表驱动（backend-api.md 第 0 节的处理表）。 */
class ApiErrorHandlingTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.close()

    private data class Case(
        val fixture: String,
        val status: Int,
        val expected: ApiFailure,
        val requests: Int,
        val waitedMs: Long,
        val offline: Boolean,
        val retryAfter: String? = null
    )

    private val retryPolicy = RetryPolicy(maxRetries = 2, defaultDelaySeconds = 1, maxDelaySeconds = 60)

    private val cases = listOf(
        Case("bad-request", 400, ApiFailure.BadRequest("请求不符合接口契约"), requests = 1, waitedMs = 0, offline = false),
        Case("unauthorized", 401, ApiFailure.Unauthorized, requests = 1, waitedMs = 0, offline = false),
        // 429：按 Retry-After 退避，最多重试 2 次，共 3 次请求、等 2 × 2 秒
        Case("rate-limited", 429, ApiFailure.RateLimited(2), requests = 3, waitedMs = 4_000, offline = false, "2"),
        Case("content-blocked", 422, ApiFailure.ContentBlocked, requests = 1, waitedMs = 0, offline = false),
        Case("upstream-unavailable", 503, ApiFailure.UpstreamUnavailable, requests = 1, waitedMs = 0, offline = true)
    )

    private fun enqueue(case: Case) {
        repeat(case.requests) {
            val builder = MockResponse.Builder()
                .code(case.status)
                .addHeader("Content-Type", "application/json")
                .body(ApiFixtures.read("errors/${case.fixture}.json"))
            case.retryAfter?.let { builder.addHeader("Retry-After", it) }
            server.enqueue(builder.build())
        }
    }

    private fun client() = FerryApiClient(
        baseUrl = server.url("/v1/"),
        tokenProvider = { "test-token" },
        retryPolicy = retryPolicy
    )

    @Test
    fun `抽取接口：五个错误码各自映射成对应的失败类型`() {
        for (case in cases) {
            tearDown()
            setUp()
            enqueue(case)
            runTest {
                val result = client().extractTerms(extractRequest())

                assertEquals(case.fixture, ApiResult.Failure(case.expected), result)
                assertEquals(case.fixture, case.offline, case.expected.isOffline)
                assertEquals(case.fixture, case.waitedMs, testScheduler.currentTime)
            }
            assertEquals(case.fixture, case.requests, server.requestCount)
        }
    }

    @Test
    fun `翻译接口：流开始前的错误以 Failed 事件结束`() {
        for (case in cases) {
            tearDown()
            setUp()
            enqueue(case)
            runTest {
                val events = client().translate(translateRequest()).toList()

                assertEquals(case.fixture, listOf(TranslateEvent.Failed(case.expected)), events)
                assertEquals(case.fixture, case.waitedMs, testScheduler.currentTime)
            }
            assertEquals(case.fixture, case.requests, server.requestCount)
        }
    }

    @Test
    fun `429 之后成功：按 Retry-After 等待后返回结果`() = runTest {
        server.enqueue(rateLimited("3"))
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        val result = client().extractTerms(extractRequest())

        assertTrue(result is ApiResult.Success)
        assertEquals(3_000, testScheduler.currentTime)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `Retry-After 缺失或不是整数秒时按默认 1 秒退避`() = runTest {
        server.enqueue(rateLimited(null))
        server.enqueue(rateLimited("Wed, 21 Oct 2026 07:28:00 GMT"))
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        val result = client().extractTerms(extractRequest())

        assertTrue(result is ApiResult.Success)
        assertEquals(2_000, testScheduler.currentTime)
    }

    @Test
    fun `Retry-After 超过上限时不等待，直接返回 RateLimited 交给上层`() = runTest {
        server.enqueue(rateLimited("3600"))

        val result = client().extractTerms(extractRequest())

        assertEquals(ApiResult.Failure(ApiFailure.RateLimited(3600)), result)
        assertEquals(0, testScheduler.currentTime)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `契约外的状态码或响应体给出 Unexpected，不重试`() = runTest {
        server.enqueue(MockResponse.Builder().code(500).body("<html>oops</html>").build())

        val result = client().extractTerms(extractRequest())

        assertEquals(ApiResult.Failure(ApiFailure.Unexpected(httpStatus = 500, code = null)), result)
        assertFalse(ApiFailure.Unexpected(500, null).isOffline)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `连不上服务时给出 Network 失败，交给离线处理`() = runTest {
        val url = server.url("/v1/")
        server.close()

        val result = FerryApiClient(url, tokenProvider = { "test-token" }).extractTerms(extractRequest())

        val failure = (result as ApiResult.Failure).failure
        assertTrue(failure is ApiFailure.Network)
        assertTrue(failure.isOffline)
    }

    private fun rateLimited(retryAfter: String?): MockResponse {
        val builder = MockResponse.Builder().code(429).body(ApiFixtures.read("errors/rate-limited.json"))
        retryAfter?.let { builder.addHeader("Retry-After", it) }
        return builder.build()
    }

    companion object {
        fun ok(body: String, contentType: String = "application/json"): MockResponse =
            MockResponse.Builder().code(200).addHeader("Content-Type", contentType).body(body).build()

        fun extractRequest(): ExtractRequest =
            FerryJson.decodeFromString(ApiFixtures.read("terms-extract/request.json"))

        fun translateRequest(): TranslateRequest =
            FerryJson.decodeFromString(ApiFixtures.read("translate/request.json"))
    }
}
