package app.ferry.course

import android.os.Bundle
import androidx.savedstate.SavedStateRegistry

/**
 * 选中、还没导入的文件，跨进程回收时的保存与恢复（Codex 第 2 轮 P1-1）。
 *
 * 只放在 Activity 自己的 [SavedStateRegistry] 里，不放进 ViewModel 的 SavedStateHandle：AndroidX Activity 1.13
 * 会把启动 Intent 的 extras 当默认参数放进 SavedStateHandle，而 MainActivity 是 exported 的，外部应用能借此
 * 塞进一个"选过的文件"、绕过选择器直接导入。registry 的内容只来自系统保存的实例状态，启动 extras 进不来。
 *
 * [current] 在保存时读当前暂存的地址（ViewModel 里的）；[restore] 在 onCreate 里取回一次。
 */
class PickedPdfState(private val registry: SavedStateRegistry, private val current: () -> String?) {
    init {
        registry.registerSavedStateProvider(KEY) {
            Bundle().apply { current()?.let { putString(URI, it) } }
        }
    }

    /** 系统交回的、上一个进程里还没导入的文件；只取一次，没有就是 null。 */
    fun restore(): String? = registry.consumeRestoredStateForKey(KEY)?.getString(URI)

    companion object {
        const val KEY = "app.ferry.course.picked_pdf"
        private const val URI = "uri"
    }
}
