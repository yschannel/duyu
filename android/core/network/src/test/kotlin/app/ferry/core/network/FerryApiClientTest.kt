package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.ok
import app.ferry.core.network.ApiErrorHandlingTest.Companion.translateRequest
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.stream.TranslateEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FerryApiClientTest {
    private lateinit var server: MockWebServer
    private var token: String? = "token-from-provider"

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.close()

    private fun client() = FerryApiClient(baseUrl = server.url("/v1/"), tokenProvider = { token })

    @Test
    fun `翻译：POST v1 translate，带令牌头，逐行给出事件`() = runTest {
        server.enqueue(ok(ApiFixtures.read("translate/stream.ndjson"), "application/x-ndjson"))

        val events = client().translate(translateRequest()).toList()

        assertEquals(4, events.size)
        assertTrue(events.last() is TranslateEvent.Done)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/translate", recorded.url.encodedPath)
        assertEquals("token-from-provider", recorded.headers["X-Duyu-Token"])
        assertEquals(
            translateRequest(),
            FerryJson.decodeFromString<TranslateRequest>(recorded.body!!.utf8())
        )
    }

    @Test
    fun `抽取：POST v1 terms extract，带令牌头，解析成响应模型`() = runTest {
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        val result = client().extractTerms(extractRequest())

        val response = (result as ApiResult.Success).value
        assertEquals(listOf("binary heap", "complete binary tree", "key"), response.terms.map { it.lemma })
        assertEquals("extract.mock", response.promptVersion)
        val recorded = server.takeRequest()
        assertEquals("/v1/terms/extract", recorded.url.encodedPath)
        assertEquals("token-from-provider", recorded.headers["X-Duyu-Token"])
        assertEquals(extractRequest(), FerryJson.decodeFromString<ExtractRequest>(recorded.body!!.utf8()))
    }

    @Test
    fun `每次请求都重新向提供者取令牌`() = runTest {
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))

        client().extractTerms(extractRequest())
        token = "rotated-token"
        client().extractTerms(extractRequest())

        assertEquals("token-from-provider", server.takeRequest().headers["X-Duyu-Token"])
        assertEquals("rotated-token", server.takeRequest().headers["X-Duyu-Token"])
    }

    @Test
    fun `没有令牌时不发请求，直接返回 Unauthorized`() = runTest {
        for (missing in listOf(null, "", "   ")) {
            token = missing

            assertEquals(ApiResult.Failure(ApiFailure.Unauthorized), client().extractTerms(extractRequest()))
            assertEquals(
                listOf(TranslateEvent.Failed(ApiFailure.Unauthorized)),
                client().translate(translateRequest()).toList()
            )
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `200 但抽取响应体不符合契约时给出 Unexpected`() = runTest {
        server.enqueue(ok("{\"terms\":[]}"))

        val result = client().extractTerms(extractRequest())

        assertEquals(ApiResult.Failure(ApiFailure.Unexpected(httpStatus = 200, code = null)), result)
    }

    @Test
    fun `令牌不出现在失败结果里`() = runTest {
        server.enqueue(ok("not json"))

        val failure = (client().extractTerms(extractRequest()) as ApiResult.Failure).failure

        assertNull(failure.toString().takeIf { it.contains("token-from-provider") })
    }
}
