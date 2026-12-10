package app.ferry.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [cancelOnCancellation] 的时序边界（单线程测试调度器，确定性复现；真实线程版见 [CancellationTest]）。
 * 调用不真正发出：只看 `Call.isCanceled`。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallCancellationTest {
    private fun call() = OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1:9/v1/").build())

    /**
     * T-15c 连跑时 CancellationTest 偶发失败查出的窗口：block 已正常返回（拿到了响应），但作用域还在等守护协程收尾时
     * 调用方被取消——`coroutineScope` 这时以取消结束、丢掉结果，取消没有经过 block 外的 catch，调用也就没被取消。
     * 这里让 block 在返回前取消外层协程，稳定落在这个窗口。
     */
    @Test
    fun `block 正常返回、作用域收尾前被取消：调用随之取消`() = runTest {
        val call = call()
        lateinit var outer: Job
        val job = launch {
            outer = currentCoroutineContext().job
            call.cancelOnCancellation {
                outer.cancel()
                "response"
            }
        }
        runCurrent()

        assertTrue(job.isCancelled)
        assertTrue("调用方已被取消、结果被丢掉时，调用也要取消", call.isCanceled())
    }

    @Test
    fun `block 正常结束且没有取消：不取消调用`() = runTest {
        val call = call()
        launch { call.cancelOnCancellation { "response" } }
        runCurrent()

        assertFalse(call.isCanceled())
    }
}
