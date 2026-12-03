package app.ferry.core.network

/**
 * 退避重试策略：只对 [ApiFailure.RateLimited] 重试（backend-api.md 第 0 节），其他失败一律不重试。
 *
 * - 等待时间按服务端的 `Retry-After`（整数秒）；没给时用 [defaultDelaySeconds]；
 * - `Retry-After` 超过 [maxDelaySeconds] 时不在本层干等，直接把 [ApiFailure.RateLimited] 交给上层；
 * - 最多重试 [maxRetries] 次。
 */
data class RetryPolicy(val maxRetries: Int = 2, val defaultDelaySeconds: Long = 1, val maxDelaySeconds: Long = 60) {
    init {
        require(maxRetries >= 0 && defaultDelaySeconds >= 0 && maxDelaySeconds >= 0)
    }

    /** 第 [attempt] 次重试（从 0 起）前要等的毫秒数；返回 null 表示不再重试。 */
    fun delayMillisFor(failure: ApiFailure, attempt: Int): Long? {
        if (failure !is ApiFailure.RateLimited || attempt >= maxRetries) return null
        val seconds = failure.retryAfterSeconds ?: defaultDelaySeconds
        return if (seconds > maxDelaySeconds) null else seconds * MILLIS_PER_SECOND
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}

/**
 * 内测令牌的提供者（backend-api.md 第 0 节）。令牌只经这个接口注入，网络层不保存、不打印；
 * 每次发请求（含 429 的重试）都重新取一次，换令牌后立即生效。返回 null、空串或含可见 ASCII 以外的字符
 * （空白、换行、非 ASCII）时视为没有可用令牌，不发请求，返回 [ApiFailure.Unauthorized]。
 */
fun interface TokenProvider {
    fun currentToken(): String?
}
