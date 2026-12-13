package app.ferry.course

import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 选中待导入的文件只经 Activity 自己的保存状态跨进程回收恢复（Codex 第 2 轮 P1-1）：
 * 外部启动 MainActivity（exported）时 Intent 里的 extras 不能被当成"用户在选择器里选过的文件"。
 */
@RunWith(RobolectricTestRunner::class)
class PickedPdfStateTest {
    private class Owner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry.createUnsafe(this)
        val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    }

    /** 一个 Activity 实例：[restored] 是系统交回的保存状态，首次启动为 null。 */
    private fun activity(restored: Bundle?) = Owner().apply {
        controller.performAttach()
        controller.performRestore(restored)
    }

    private fun saveOf(owner: Owner): Bundle = Bundle().also { owner.controller.performSave(it) }

    @Test
    fun heldUriComesBackAfterProcessRecreation() {
        val before = activity(null)
        PickedPdfState(before.savedStateRegistry) { "content://doc/1" }

        val after = activity(saveOf(before))

        assertEquals("content://doc/1", PickedPdfState(after.savedStateRegistry) { null }.restore())
    }

    @Test
    fun nothingHeldRestoresNothing() {
        val before = activity(null)
        PickedPdfState(before.savedStateRegistry) { null }

        assertNull(PickedPdfState(activity(saveOf(before)).savedStateRegistry) { null }.restore())
    }

    @Test
    fun launchExtrasAreNeverTakenForAPickedFile() {
        // 外部应用能控制的只有启动 Intent 的 extras；把能想到的键名都放进去，也不能变成待导入的文件
        val extras = Bundle().apply {
            putString("picked_pdf_uri", "content://evil/1")
            putString(PickedPdfState.KEY, "content://evil/2")
            putBundle(PickedPdfState.KEY, Bundle().apply { putString("uri", "content://evil/3") })
        }

        assertNull(PickedPdfState(activity(null).savedStateRegistry) { null }.restore())
        // 即使这份 extras 被错当成保存状态交回，顶层的同名键也不在 registry 的命名空间里
        assertNull(PickedPdfState(activity(extras).savedStateRegistry) { null }.restore())
    }

    @Test
    fun restoreIsConsumedOnce() {
        val before = activity(null)
        PickedPdfState(before.savedStateRegistry) { "content://doc/1" }
        val after = activity(saveOf(before))
        val state = PickedPdfState(after.savedStateRegistry) { null }

        assertEquals("content://doc/1", state.restore())
        assertNull(state.restore())
    }
}
