package app.ferry.core.network

import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 渡语后端的客户端（backend-api.md 第 0、2、3 节）。App 的网络调用只经过这里（android/AGENTS.md）。
 *
 * - [baseUrl] 指向 `.../v1/`；令牌由 [tokenProvider] 注入，每个请求带 `X-Duyu-Token`；
 * - 429 按 [retryPolicy] 退避重试，其余错误码映射成 [ApiFailure] 交给上层；
 * - 阻塞的网络读写在 [ioDispatcher] 上执行；退避等待在调用方的协程里，测试可用虚拟时间。
 * - 不记录任何日志：请求体含用户原文，令牌也不能出现在日志里。
 * - 不跟随任何重定向（注入的客户端开着也一样）：OkHttp 跨源重定向只去掉 `Authorization` 等内置敏感头，
 *   自定义的 `X-Duyu-Token` 会被带到别的源，307/308 还会连正文（用户原文）一起转发。契约里没有重定向，
 *   3xx 一律按契约外响应 [ApiFailure.Unexpected] 处理。
 */
class FerryApiClient(
    private val baseUrl: HttpUrl,
    private val tokenProvider: TokenProvider,
    httpClient: OkHttpClient = OkHttpClient(),
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val httpClient: OkHttpClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** `POST /v1/terms/extract`。 */
    suspend fun extractTerms(request: ExtractRequest): ApiResult<ExtractResponse> {
        val json = FerryJson.encodeToString(ExtractRequest.serializer(), request)
        val opened = when (val outcome = open("terms/extract", json)) {
            is Opened.Failed -> return ApiResult.Failure(outcome.failure)
            is Opened.Ok -> outcome
        }
        val response = opened.response
        // 收到响应头后被取消：取消调用让阻塞的读退出；finally 再关一次响应体（关闭是幂等的）
        return try {
            opened.call.cancelOnCancellation { withContext(ioDispatcher) { decodeExtract(response) } }
        } finally {
            response.close()
        }
    }

    private fun decodeExtract(response: Response): ApiResult<ExtractResponse> = try {
        val body = response.use { it.body.string() }
        ApiResult.Success(FerryJson.decodeFromString(ExtractResponse.serializer(), body))
    } catch (@Suppress("SwallowedException") e: SerializationException) {
        // 故意转成类型化结果：异常信息里带响应片段，不往外传
        ApiResult.Failure(ApiFailure.Unexpected(response.code, code = null))
    } catch (e: IOException) {
        ApiResult.Failure(ApiFailure.Network(e.javaClass.simpleName))
    }

    /**
     * `POST /v1/translate`：按到达顺序给出 [TranslateEvent]，最后恰好一个终止事件
     * （[TranslateEvent.Done]、[TranslateEvent.MissingDone]、[TranslateEvent.Interrupted]、[TranslateEvent.Failed]）。
     */
    fun translate(request: TranslateRequest): Flow<TranslateEvent> = flow {
        val json = FerryJson.encodeToString(TranslateRequest.serializer(), request)
        when (val opened = open("translate", json)) {
            is Opened.Failed -> emit(TranslateEvent.Failed(opened.failure))
            // 收集方不再要（阅读页关闭、用户取消）时，finally 保证响应体关闭，哪怕读流还没开始
            is Opened.Ok -> try {
                readStream(opened).collect { emit(it) }
            } finally {
                opened.response.close()
            }
        }
    }

    /** 流式正文在 [ioDispatcher] 上阻塞读；收集方被取消时取消调用，阻塞的读立刻退出。 */
    private fun readStream(opened: Opened.Ok): Flow<TranslateEvent> = flow {
        opened.call.cancelOnCancellation {
            opened.response.use { for (event in NdjsonStreamReader.read(it.body.source())) emit(event) }
        }
    }.flowOn(ioDispatcher)

    /** 发出请求，拿到 2xx 响应或一个失败；429 在这里退避重试，每次重试都重新取令牌。 */
    private suspend fun open(path: String, json: String): Opened {
        var outcome = sendOnce(path, json)
        var attempt = 0
        while (outcome is Opened.Failed) {
            val wait = retryPolicy.delayMillisFor(outcome.failure, attempt) ?: break
            delay(wait)
            attempt++
            outcome = sendOnce(path, json)
        }
        return outcome
    }

    /** 没有可用令牌时不发请求，直接给 [ApiFailure.Unauthorized]。 */
    private suspend fun sendOnce(path: String, json: String): Opened {
        val token = tokenProvider.currentToken()?.takeIf(::isValidToken)
            ?: return Opened.Failed(ApiFailure.Unauthorized)
        return executeOnce(buildRequest(path, json, token))
    }

    /** 等响应头期间被取消时同样取消调用（不然 execute 会一直阻塞到服务端回应）。 */
    private suspend fun executeOnce(request: Request): Opened = try {
        val call = httpClient.newCall(request)
        var received: Response? = null
        val response = try {
            call.cancelOnCancellation { withContext(ioDispatcher) { call.execute().also { received = it } } }
        } catch (e: CancellationException) {
            received?.close() // execute 已返回、结果被 withContext 丢掉：关掉它，连接才能释放
            throw e
        }
        if (response.isSuccessful) {
            Opened.Ok(call, response)
        } else {
            Opened.Failed(readFailure(call, response))
        }
    } catch (e: IOException) {
        Opened.Failed(ApiFailure.Network(e.javaClass.simpleName))
    }

    private fun buildRequest(path: String, json: String, token: String): Request = Request.Builder()
        .url(baseUrl.resolve(path) ?: error("无法拼出接口地址：$path"))
        .header(TOKEN_HEADER, token)
        .post(json.toRequestBody(JSON_MEDIA_TYPE))
        .build()

    /**
     * 非 2xx 时读完错误正文再映射错误码。服务端发了响应头后挂住正文时，读同样会阻塞，所以也要在取消时取消调用
     * （T-15b 审查留下的待办）；finally 再关一次响应（关闭是幂等的），取消发生在读之前也不会漏关。
     */
    private suspend fun readFailure(call: Call, response: Response): ApiFailure = try {
        call.cancelOnCancellation { withContext(ioDispatcher) { toFailure(response) } }
    } finally {
        response.close()
    }

    private fun toFailure(response: Response): ApiFailure = response.use {
        val retryAfter = ErrorMapping.parseRetryAfter(it.header("Retry-After"))
        ErrorMapping.fromResponse(it.code, it.body.string(), retryAfter)
    }

    private sealed interface Opened {
        data class Ok(val call: Call, val response: Response) : Opened

        data class Failed(val failure: ApiFailure) : Opened
    }

    companion object {
        const val TOKEN_HEADER = "X-Duyu-Token"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * 令牌只允许可见 ASCII（`!`..`~`）。其他字符交给 OkHttp 会抛出 IllegalArgumentException，
         * 而它的消息里带着头的值（OkHttp 只对 `Authorization` 等内置敏感头省略），令牌会进崩溃日志；
         * 所以在这里先挡下，按没有令牌处理。
         */
        private fun isValidToken(token: String): Boolean = token.isNotEmpty() && token.all { it in '!'..'~' }
    }
}
