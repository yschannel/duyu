package app.ferry.core.network

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.Call

/**
 * 执行 [block]（其中阻塞地发请求或读正文）；执行期间所在协程被取消时，立即取消这个 OkHttp 调用。
 *
 * OkHttp 在 socket 上阻塞读，协程取消打断不了它：不取消调用的话，`withContext` 会一直等到服务端发完
 * （翻译和抽取单次最长约 300 秒到 11 分钟），连接和服务端的模型调用都白白挂着。取消调用后阻塞的读立刻
 * 抛 IOException，`block` 退出，调用方的 `use` 关闭响应体。
 *
 * 做法：在同一个作用域里挂一个只等取消的守护协程；作用域被取消时守护协程先收到取消，在 `finally` 里取消调用。
 * [block] 正常结束后不再取消（已完成的调用不必取消，也免得 EventListener 收到多余的 canceled）。
 * [block] 以取消结束时也取消调用：`withContext` 有即时取消语义，阻塞的 `execute` 已经返回、调用方却已被取消时，
 * 它会丢掉拿到的响应直接抛取消；这时守护协程可能已看到"已结束"而不动手，只能在这里补上。
 * 同理，[block] 正常返回后、作用域等守护协程收尾时被取消，`coroutineScope` 也会以取消结束、丢掉结果（T-15c 连跑时
 * 查出）：所以 catch 包在整个作用域外面，凡是以取消离开的都取消调用。
 */
internal suspend fun <T> Call.cancelOnCancellation(block: suspend () -> T): T = try {
    coroutineScope {
        val finished = AtomicBoolean(false)
        val guard = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!finished.get()) this@cancelOnCancellation.cancel()
            }
        }
        try {
            block()
        } finally {
            finished.set(true)
            guard.cancel()
        }
    }
} catch (e: CancellationException) {
    cancel()
    throw e
}
