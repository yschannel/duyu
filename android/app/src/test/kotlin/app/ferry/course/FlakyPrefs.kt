package app.ferry.course

import android.content.SharedPreferences

/**
 * 包一层真实的 SharedPreferences，[failCommits] 为 true 时模拟"写盘失败"：和 Android 的实现一样，
 * commit() 先改内存、再写盘，写盘失败只返回 false，内存里的新值留着（Codex 第 1 轮 P1-1）。
 */
class FlakyPrefs(private val real: SharedPreferences) : SharedPreferences by real {
    var failCommits = false
    var commits = 0

    override fun edit(): SharedPreferences.Editor = FlakyEditor(real.edit())

    private inner class FlakyEditor(private val inner: SharedPreferences.Editor) : SharedPreferences.Editor by inner {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            inner.putString(key, value)
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply { inner.remove(key) }

        override fun commit(): Boolean {
            commits++
            inner.apply() // 内存一定更新
            return !failCommits
        }
    }
}
