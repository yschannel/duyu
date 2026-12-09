package app.ferry.core.network

import app.ferry.core.network.model.ApiErrorBody
import app.ferry.core.network.model.ContractCodes
import app.ferry.core.network.model.contractCode
import app.ferry.core.network.model.redacted

/**
 * 请求级失败，按 backend-api.md 第 0 节的错误码表分类；上层按类型决定怎么处理：
 *
 * | 类型 | 客户端处理 |
 * |---|---|
 * | [BadRequest] | 记录日志，不重试 |
 * | [Unauthorized] | 提示令牌无效 |
 * | [RateLimited] | 本层已按 `Retry-After` 退避重试；重试用完或等待超过上限后才交给上层 |
 * | [ContentBlocked] | 本次请求的段落显示原文，标注"无法翻译该段" |
 * | [UpstreamUnavailable]、[Network] | 交给离线处理（第 5 节，T-19 / T-25），见 [isOffline] |
 * | [Unexpected] | 契约外的状态码或响应体，按不可重试处理 |
 */
sealed interface ApiFailure {
    /** [message] 是服务端的说明，可能回显请求内容，toString 只给长度（诊断规则见 Redaction.kt）。 */
    data class BadRequest(val message: String) : ApiFailure {
        override fun toString(): String = "BadRequest(message=${redacted(message)})"
    }

    data object Unauthorized : ApiFailure

    /** [retryAfterSeconds] 为服务端最后一次给出的等待秒数；没给或不是整数秒时为 null。 */
    data class RateLimited(val retryAfterSeconds: Long?) : ApiFailure

    data object ContentBlocked : ApiFailure

    data object UpstreamUnavailable : ApiFailure

    /** 连不上、超时或读写中断；[reason] 只放异常类名，不带地址、令牌或正文。 */
    data class Network(val reason: String) : ApiFailure

    /** [code] 来自服务端，可能不在契约里：toString 只原样打印契约码，其余只给长度。 */
    data class Unexpected(val httpStatus: Int, val code: String?) : ApiFailure {
        override fun toString(): String =
            "Unexpected(httpStatus=$httpStatus, code=${contractCode(code, ContractCodes.ERROR_CODES)})"
    }
}

/** 是否应交给离线降级处理（backend-api.md 第 5 节：网络断开或收到 `UPSTREAM_UNAVAILABLE`）。 */
val ApiFailure.isOffline: Boolean
    get() = this is ApiFailure.UpstreamUnavailable || this is ApiFailure.Network

/** 请求结果：成功的值或一个 [ApiFailure]。 */
sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>

    data class Failure(val failure: ApiFailure) : ApiResult<Nothing>
}

internal object ErrorMapping {
    private const val HTTP_BAD_REQUEST = 400
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_UNPROCESSABLE = 422
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_SERVICE_UNAVAILABLE = 503

    /** 错误码 → HTTP 状态；码的集合须与 [ContractCodes.ERROR_CODES] 一致（DiagnosticRedactionTest 核对）。 */
    internal val contract = mapOf(
        "BAD_REQUEST" to HTTP_BAD_REQUEST,
        "UNAUTHORIZED" to HTTP_UNAUTHORIZED,
        "CONTENT_BLOCKED" to HTTP_UNPROCESSABLE,
        "RATE_LIMITED" to HTTP_TOO_MANY_REQUESTS,
        "UPSTREAM_UNAVAILABLE" to HTTP_SERVICE_UNAVAILABLE
    )

    /**
     * 把非 2xx 响应映射成 [ApiFailure]。错误码和 HTTP 状态必须与契约表一致才按该码处理；
     * 对不上（或响应体不是契约里的错误体）时给 [ApiFailure.Unexpected]，不猜。
     */
    fun fromResponse(httpStatus: Int, body: String?, retryAfterSeconds: Long?): ApiFailure {
        val error = body?.let { runCatching { FerryJson.decodeFromString(ApiErrorBody.serializer(), it) }.getOrNull() }
        val code = error?.error?.code
        if (code == null || contract[code] != httpStatus) return ApiFailure.Unexpected(httpStatus, code)
        return when (code) {
            "BAD_REQUEST" -> ApiFailure.BadRequest(error.error.message)
            "UNAUTHORIZED" -> ApiFailure.Unauthorized
            "CONTENT_BLOCKED" -> ApiFailure.ContentBlocked
            "RATE_LIMITED" -> ApiFailure.RateLimited(retryAfterSeconds)
            else -> ApiFailure.UpstreamUnavailable
        }
    }

    /** `Retry-After` 只认整数秒（服务端按整数秒、向上取整给出）；HTTP 日期等其他写法返回 null。 */
    fun parseRetryAfter(header: String?): Long? =
        header?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toLongOrNull()
}
