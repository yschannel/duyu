package app.ferry.di

import android.util.Log
import app.ferry.BuildConfig
import app.ferry.core.network.FerryApiClient
import app.ferry.core.network.TokenProvider
import app.ferry.core.network.http.RedactingLogInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * 后端客户端（T-15a）。地址和令牌来自 BuildConfig：debug 构建从 android/local.properties 的 `ferry.baseUrl`、
 * `ferry.token` 注入，release 构建为空（本人 12/9 决定）。地址或令牌缺一项时按"没有令牌"处理：不发请求，
 * 上层收到 Unauthorized，阅读页提示"没有配置内测令牌"。
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    /**
     * `/v1/terms/extract` 一批最多 40 段：服务端把它拆成几次模型调用并发执行，每次最长 300 秒（T-14 网关超时），
     * 输出不合法时还会再调一次。正文要等全部完成才返回，所以读超时取 11 分钟，留出一次修复调用的余量。
     */
    private const val READ_TIMEOUT_SECONDS = 660L
    private const val HTTP_LOG_TAG = "FerryHttp"

    /** 地址没配时的占位：令牌提供者此时返回 null，客户端不会真的发请求。 */
    private val UNCONFIGURED_BASE_URL: HttpUrl = checkNotNull("http://127.0.0.1/v1/".toHttpUrlOrNull())

    @Provides
    @Singleton
    fun httpClient(): OkHttpClient = OkHttpClient.Builder()
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .apply {
            // 只在 debug 构建挂日志：只记方法、路径、状态码和长度，不记令牌和正文
            if (BuildConfig.DEBUG) addInterceptor(RedactingLogInterceptor { Log.d(HTTP_LOG_TAG, it) })
        }
        .build()

    @Provides
    @Singleton
    fun apiClient(httpClient: OkHttpClient): FerryApiClient {
        val baseUrl = configuredBaseUrl(BuildConfig.FERRY_BASE_URL)
        val token = BuildConfig.FERRY_TOKEN
        val tokenProvider = TokenProvider { token.takeIf { baseUrl != null && it.isNotEmpty() } }
        return FerryApiClient(baseUrl ?: UNCONFIGURED_BASE_URL, tokenProvider, httpClient)
    }

    /** 配置里的地址补上结尾的 `/`（相对路径 `terms/extract` 要拼在 `.../v1/` 之后）；不是合法地址时为 null。 */
    internal fun configuredBaseUrl(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return (if (trimmed.endsWith("/")) trimmed else "$trimmed/").toHttpUrlOrNull()
    }
}
