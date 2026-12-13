package app.ferry.course

import android.content.SharedPreferences

/**
 * 内存和磁盘分开记的 SharedPreferences，用来模拟"写盘失败"（Codex 第 1 轮 P1-1）。和 Android 的实现一样：
 * commit() 先改内存，再把整个内存表写盘；写盘失败只返回 false，内存里的新值留着、磁盘还是旧的。
 * [failCommits] 为 true 时每次 commit 都失败；[failOn] 里的序号（从 1 数）那几次失败。
 * [restart] 模拟进程重启：新实例的内存从磁盘读回。
 */
class FlakyPrefs(disk: Map<String, String> = emptyMap()) : SharedPreferences {
    private val memory = disk.toMutableMap()
    var disk: Map<String, String> = disk.toMap()
        private set
    var failCommits = false
    val failOn = mutableSetOf<Int>()
    var commits = 0

    fun restart(): FlakyPrefs = FlakyPrefs(disk)

    override fun getString(key: String?, defValue: String?): String? = memory[key] ?: defValue

    override fun contains(key: String?): Boolean = key in memory

    override fun getAll(): Map<String, *> = memory.toMap()

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = unsupported()

    override fun getInt(key: String?, defValue: Int) = unsupported()

    override fun getLong(key: String?, defValue: Long) = unsupported()

    override fun getFloat(key: String?, defValue: Float) = unsupported()

    override fun getBoolean(key: String?, defValue: Boolean) = unsupported()

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
        unsupported()

    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) =
        unsupported()

    private inner class Editor : SharedPreferences.Editor {
        private val edits = mutableListOf<(MutableMap<String, String>) -> Unit>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            edits += { m -> if (value == null) m.remove(key) else m[key] = value }
        }

        override fun remove(key: String): SharedPreferences.Editor = apply { edits += { m -> m.remove(key) } }

        override fun clear(): SharedPreferences.Editor = apply { edits += { m -> m.clear() } }

        override fun commit(): Boolean {
            commits++
            edits.forEach { it(memory) } // 内存一定更新
            val ok = !failCommits && commits !in failOn
            if (ok) disk = memory.toMap()
            return ok
        }

        /** apply 不报告结果；这里当作写盘成功。 */
        override fun apply() {
            edits.forEach { it(memory) }
            disk = memory.toMap()
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?) = unsupported()

        override fun putInt(key: String?, value: Int) = unsupported()

        override fun putLong(key: String?, value: Long) = unsupported()

        override fun putFloat(key: String?, value: Float) = unsupported()

        override fun putBoolean(key: String?, value: Boolean) = unsupported()
    }
}

private fun unsupported(): Nothing = throw UnsupportedOperationException("FlakyPrefs 只支持字符串")
