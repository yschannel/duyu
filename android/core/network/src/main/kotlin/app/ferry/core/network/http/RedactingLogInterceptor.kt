package app.ferry.core.network.http

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * HTTP 日志拦截器（AGENTS.md 第 5 节隐私）：默认什么都不记，只放行这几项——方法、路径（不含查询参数）、
 * 状态码、正文字节数，失败时的异常类名。请求头（含 `X-Duyu-Token`）、请求正文（用户原文）、
 * 响应正文、查询参数、主机名一律不记。不读正文，所以不影响 NDJSON 流的逐行到达。
 *
 * 日志输出经 [log] 注入，本模块保持纯 JVM；App 只在 debug 构建里挂上它。
 */
class RedactingLogInterceptor(private val log: (String) -> Unit) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath
        log("--> ${request.method} $path (${request.body?.contentLength() ?: 0}-byte body)")
        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            log("<-- FAILED $path ${e.javaClass.simpleName}")
            throw e
        }
        log("<-- ${response.code} $path (${response.body.contentLength()}-byte body)")
        return response
    }
}
