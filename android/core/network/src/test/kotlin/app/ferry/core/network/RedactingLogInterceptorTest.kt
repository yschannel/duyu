package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.ok
import app.ferry.core.network.ToStringRedactionTest.Companion.sameLengthOther
import app.ferry.core.network.http.RedactingLogInterceptor
import java.io.IOException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * HTTP 日志拦截器（T-15 转入用例）：只记方法、路径、状态码和正文长度；令牌头、请求正文（用户原文）、
 * 响应正文、查询参数一律不记。用"等长替换"比较：换一个等长的令牌和原文，日志必须逐字相同。
 */
class RedactingLogInterceptorTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.close()

    private suspend fun logsFor(token: String, swapContent: Boolean): List<String> {
        val lines = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor(RedactingLogInterceptor { lines += it }).build()
        server.enqueue(ok(ApiFixtures.read("terms-extract/response.json")))
        val request = extractRequest().let { r ->
            if (!swapContent) r else r.copy(segments = r.segments.map { it.copy(text = sameBytesOther(it.text)) })
        }
        FerryApiClient(server.url("/v1/"), tokenProvider = { token }, httpClient = http).extractTerms(request)
        return lines
    }

    /** 日志里的正文长度按 UTF-8 字节计：替换串要保持字节数（JSON 里不转义的 ASCII 字母 x / y）。 */
    private fun sameBytesOther(text: String): String = buildString {
        text.codePoints().forEach { cp -> append("x".repeat(String(Character.toChars(cp)).toByteArray().size)) }
    }

    @Test
    fun `日志不含令牌、原文和响应正文，换等长的令牌和原文后逐字相同`() = runTest {
        val token = "fake-token-for-log-test"
        val logs = logsFor(token, swapContent = false)
        val swapped = logsFor(sameLengthOther(token), swapContent = true)

        assertEquals(2, logs.size)
        assertEquals(logs, swapped)
        val all = logs.joinToString("\n")
        assertFalse(all, all.contains(token))
        assertFalse(all, all.contains(FerryApiClient.TOKEN_HEADER, ignoreCase = true))
        for (segment in extractRequest().segments) assertFalse(all, all.contains(segment.text))
        assertFalse(all, all.contains("binary heap"))
    }

    @Test
    fun `日志只有方法、路径、状态码`() = runTest {
        val logs = logsFor("tok-1", swapContent = false)

        assertTrue(logs[0], logs[0].startsWith("--> POST /v1/terms/extract"))
        assertTrue(logs[1], logs[1].startsWith("<-- 200 /v1/terms/extract"))
    }

    @Test
    fun `查询参数不进日志`() = runTest {
        val lines = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor(RedactingLogInterceptor { lines += it }).build()
        server.enqueue(MockResponse.Builder().code(200).build())

        http.newCall(okhttp3.Request.Builder().url(server.url("/v1/health?q=secret-text")).build()).execute().close()

        assertFalse(lines.toString(), lines.toString().contains("secret-text"))
    }

    @Test
    fun `连接失败时只记异常类名，异常照常抛给调用方`() = runTest {
        val lines = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor(RedactingLogInterceptor { lines += it }).build()
        val url = server.url("/v1/health")
        server.close() // 连不上

        val thrown = runCatching {
            http.newCall(okhttp3.Request.Builder().url(url).build()).execute()
        }.exceptionOrNull()

        assertTrue(thrown is IOException)
        assertEquals(2, lines.size)
        assertEquals("<-- FAILED /v1/health ${thrown!!.javaClass.simpleName}", lines[1])
    }
}
