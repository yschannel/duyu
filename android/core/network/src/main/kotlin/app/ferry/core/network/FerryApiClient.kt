package app.ferry.core.network

import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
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
 */
class FerryApiClient(
    private val baseUrl: HttpUrl,
    private val tokenProvider: TokenProvider,
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** `POST /v1/terms/extract`。 */
    suspend fun extractTerms(request: ExtractRequest): ApiResult<ExtractResponse> {
        val json = FerryJson.encodeToString(ExtractRequest.serializer(), request)
        val response = when (val opened = open("terms/extract", json)) {
            is Opened.Failed -> return ApiResult.Failure(opened.failure)
            is Opened.Ok -> opened.response
        }
        return withContext(ioDispatcher) {
            try {
                val body = response.use { it.body.string() }
                ApiResult.Success(FerryJson.decodeFromString(ExtractResponse.serializer(), body))
            } catch (@Suppress("SwallowedException") e: SerializationException) {
                // 故意转成类型化结果：异常信息里带响应片段，不往外传
                ApiResult.Failure(ApiFailure.Unexpected(response.code, code = null))
            } catch (e: IOException) {
                ApiResult.Failure(ApiFailure.Network(e.javaClass.simpleName))
            }
        }
    }

    /**
     * `POST /v1/translate`：按到达顺序给出 [TranslateEvent]，最后恰好一个终止事件
     * （[TranslateEvent.Done]、[TranslateEvent.MissingDone]、[TranslateEvent.Interrupted]、[TranslateEvent.Failed]）。
     */
    fun translate(request: TranslateRequest): Flow<TranslateEvent> = flow {
        val json = FerryJson.encodeToString(TranslateRequest.serializer(), request)
        when (val opened = open("translate", json)) {
            is Opened.Failed -> emit(TranslateEvent.Failed(opened.failure))
            is Opened.Ok -> readStream(opened.response).collect { emit(it) }
        }
    }

    private fun readStream(response: Response): Flow<TranslateEvent> = flow {
        response.use { for (event in NdjsonStreamReader.read(it.body.source())) emit(event) }
    }.flowOn(ioDispatcher)

    /** 发出请求，拿到 2xx 响应或一个失败；没有令牌时不发请求；429 在这里退避重试。 */
    private suspend fun open(path: String, json: String): Opened {
        val token = tokenProvider.currentToken()?.takeIf { it.isNotBlank() }
            ?: return Opened.Failed(ApiFailure.Unauthorized)
        val request = buildRequest(path, json, token)
        var outcome = executeOnce(request)
        var attempt = 0
        while (outcome is Opened.Failed) {
            val wait = retryPolicy.delayMillisFor(outcome.failure, attempt) ?: break
            delay(wait)
            attempt++
            outcome = executeOnce(request)
        }
        return outcome
    }

    private suspend fun executeOnce(request: Request): Opened = try {
        val response = withContext(ioDispatcher) { httpClient.newCall(request).execute() }
        if (response.isSuccessful) {
            Opened.Ok(response)
        } else {
            Opened.Failed(withContext(ioDispatcher) { toFailure(response) })
        }
    } catch (e: IOException) {
        Opened.Failed(ApiFailure.Network(e.javaClass.simpleName))
    }

    private fun buildRequest(path: String, json: String, token: String): Request = Request.Builder()
        .url(baseUrl.resolve(path) ?: error("无法拼出接口地址：$path"))
        .header(TOKEN_HEADER, token)
        .post(json.toRequestBody(JSON_MEDIA_TYPE))
        .build()

    private fun toFailure(response: Response): ApiFailure = response.use {
        val retryAfter = ErrorMapping.parseRetryAfter(it.header("Retry-After"))
        ErrorMapping.fromResponse(it.code, it.body.string(), retryAfter)
    }

    private sealed interface Opened {
        data class Ok(val response: Response) : Opened

        data class Failed(val failure: ApiFailure) : Opened
    }

    companion object {
        const val TOKEN_HEADER = "X-Duyu-Token"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
