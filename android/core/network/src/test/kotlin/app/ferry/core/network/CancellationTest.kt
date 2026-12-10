package app.ferry.core.network

import app.ferry.core.network.ApiErrorHandlingTest.Companion.extractRequest
import app.ferry.core.network.ApiErrorHandlingTest.Companion.translateRequest
import app.ferry.core.network.stream.TranslateEvent
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 协程取消时 OkHttp 调用也要取消（T-15b）：否则阅读页关了，后台仍挂着最长 11 分钟的连接，
 * 服务端照样调模型。三个阶段各测一次：等响应头时、读流式正文到一半时、读非流式正文时。
 * 用真实线程和真实时钟：OkHttp 在自己的线程上阻塞读 socket，虚拟时间管不到。
 */
class CancellationTest {
    private lateinit var server: MockWebServer
    private val canceled = CountDownLatch(1)
    private val finished = CountDownLatch(1)
    private val headersReceived = CountDownLatch(1)
    private val release = CountDownLatch(1)

    @Volatile private var onHeaders: () -> Unit = {}

    private val listener = object : EventListener() {
        override fun canceled(call: Call) = canceled.countDown()

        override fun responseHeadersEnd(call: Call, response: Response) {
            onHeaders()
            headersReceived.countDown()
        }

        override fun callEnd(call: Call) = finished.countDown()

        override fun callFailed(call: Call, ioe: IOException) = finished.countDown()
    }

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        release.countDown()
        server.close()
    }

    private fun client() = FerryApiClient(
        baseUrl = server.url("/v1/"),
        tokenProvider = { "token" },
        httpClient = OkHttpClient.Builder().eventListener(listener).build()
    )

    private fun assertCallCanceledAndReleased() {
        assertTrue("OkHttp 调用没有被取消", canceled.await(WAIT_SECONDS, TimeUnit.SECONDS))
        assertTrue("调用没有结束（连接仍挂着）", finished.await(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    @Test
    fun `等响应头时取消：OkHttp 调用随之取消`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).headersDelay(STALL_SECONDS, TimeUnit.SECONDS).build())
        val job = CoroutineScope(Dispatchers.Default).launch { client().translate(translateRequest()).collect {} }

        server.takeRequest(WAIT_SECONDS, TimeUnit.SECONDS)
        withTimeout(WAIT_SECONDS * MILLIS) { job.cancelAndJoin() }

        assertCallCanceledAndReleased()
    }

    @Test
    fun `流式正文读到一半时取消：调用取消，响应体关闭`() = runBlocking {
        val firstLine = ApiFixtures.read("translate/stream.ndjson").lineSequence().first() + "\n"
        server.enqueue(stalledAfter(firstLine, "application/x-ndjson"))
        val firstSegment = CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.Default).launch {
            client().translate(translateRequest()).collect {
                if (it is TranslateEvent.Segment) firstSegment.complete(Unit)
            }
        }

        withTimeout(WAIT_SECONDS * MILLIS) { firstSegment.await() }
        withTimeout(WAIT_SECONDS * MILLIS) { job.cancelAndJoin() }

        assertCallCanceledAndReleased()
    }

    @Test
    fun `抽取收到响应头、读正文时取消：调用取消，响应体关闭`() = runBlocking {
        server.enqueue(stalledAfter("{\"terms\":", "application/json"))
        val job = CoroutineScope(Dispatchers.Default).launch { client().extractTerms(extractRequest()) }

        assertTrue("没有收到响应头", headersReceived.await(WAIT_SECONDS, TimeUnit.SECONDS))
        withTimeout(WAIT_SECONDS * MILLIS) { job.cancelAndJoin() }

        assertCallCanceledAndReleased()
    }

    /**
     * 响应头已到、`execute` 已返回，但调用方协程还没恢复时被取消：`withContext` 按即时取消语义丢掉结果，
     * 这时也要取消调用（否则响应既没人关也没人取消，连接一直挂着）。调用方放在单线程上，响应头一到就塞一个
     * 阻塞任务占住这个线程，让"恢复"排在取消之前，稳定走到这条分支。
     */
    @Test
    fun `响应头刚到、还没交回调用方时取消：调用取消，响应关闭`() = runBlocking {
        server.enqueue(stalledAfter("{\"terms\":", "application/json"))
        val executor = Executors.newSingleThreadExecutor()
        val callerBusy = CountDownLatch(1)
        val letCallerGo = CountDownLatch(1)
        onHeaders = {
            executor.execute {
                callerBusy.countDown()
                letCallerGo.await(WAIT_SECONDS, TimeUnit.SECONDS)
            }
        }
        try {
            val caller = CoroutineScope(executor.asCoroutineDispatcher())
            val job = caller.launch { client().extractTerms(extractRequest()) }
            assertTrue("没有收到响应头", callerBusy.await(WAIT_SECONDS, TimeUnit.SECONDS))
            Thread.sleep(RESUME_QUEUED_MILLIS)
            job.cancel()
            letCallerGo.countDown()
            withTimeout(WAIT_SECONDS * MILLIS) { job.join() }

            assertCallCanceledAndReleased()
        } finally {
            executor.shutdownNow()
        }
    }

    /**
     * 发出响应头和 [prefix] 后挂住，直到测试结束才放行。不用 `throttleBody`：mockwebserver3 的它同时节流
     * 读请求体，翻译请求体比前缀长，服务端会卡在读请求上，测到的就成了"等响应头"阶段。
     */
    private fun stalledAfter(prefix: String, contentType: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", contentType)
        .body(object : MockResponseBody {
            override val contentLength: Long = -1L

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(prefix)
                sink.flush()
                release.await(STALL_SECONDS, TimeUnit.SECONDS)
            }
        })
        .build()

    private companion object {
        const val WAIT_SECONDS = 5L
        const val STALL_SECONDS = 60L
        const val MILLIS = 1_000L
        const val RESUME_QUEUED_MILLIS = 300L
    }
}
