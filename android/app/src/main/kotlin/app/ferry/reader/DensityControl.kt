package app.ferry.reader

import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel

/**
 * 密度滑杆和"今天累了"的记账（t-18-fade-ui.md 第 5 节，由 [ReaderViewModel] 持有，只在主线程上调用）：
 *
 * - "累了"本身是 [Density.Tired]，按下时把之前那一档记进 [ReaderState.densityBeforeTired]，恢复时回到它；
 * - 累了期间滑杆是灰的，万一还有滑杆的档位发来也忽略（只能经"恢复渐隐"离开）；
 * - 进程重建后界面交还的密度（[ReaderIntent.RestoreDensity]）只在读者还没在这个 ViewModel 里动过密度时生效。
 *   和模式一样存在 Activity 的保存状态里，不读 SavedStateHandle（本人 12/14 定，T-16b 的教训）。
 */
internal class DensityControl {
    private var chosen = false

    /** 把一个密度意图变成新状态；不是密度意图时原样返回。 */
    fun apply(s: ReaderState, intent: ReaderIntent): ReaderState = when (intent) {
        is ReaderIntent.SetDensity -> set(s, intent.density)
        ReaderIntent.Tired -> tired(s)
        ReaderIntent.ResumeFade -> resume(s)
        is ReaderIntent.RestoreDensity -> restore(s, intent.density, intent.beforeTired)
        else -> s
    }

    fun set(s: ReaderState, density: Density): ReaderState {
        chosen = true
        return when {
            s.density == Density.Tired -> s
            density == Density.Tired -> tired(s)
            else -> s.copy(density = density, densityBeforeTired = null)
        }
    }

    fun tired(s: ReaderState): ReaderState {
        chosen = true
        if (s.density == Density.Tired) return s
        return s.copy(density = Density.Tired, densityBeforeTired = s.density)
    }

    fun resume(s: ReaderState): ReaderState {
        chosen = true
        if (s.density != Density.Tired) return s
        return s.copy(density = s.densityBeforeTired ?: Density.Auto, densityBeforeTired = null)
    }

    fun restore(s: ReaderState, density: Density, beforeTired: Density?): ReaderState {
        if (chosen) return s
        chosen = true
        val before = if (density == Density.Tired) beforeTired?.takeIf { it != Density.Tired } else null
        return s.copy(density = density, densityBeforeTired = before)
    }
}

private const val AUTO = "auto"
private const val TIRED = "tired"

/** 存进保存状态的写法：auto、tired，或 FadeLevel 的名字。 */
internal fun encodeDensity(density: Density): String = when (density) {
    Density.Auto -> AUTO
    Density.Tired -> TIRED
    is Density.Manual -> density.level.name
}

/** 认不出的值返回 null（不交还）。 */
internal fun decodeDensity(value: String): Density? = when (value) {
    AUTO -> Density.Auto
    TIRED -> Density.Tired
    else -> FadeLevel.entries.firstOrNull { it.name == value }?.let { Density.Manual(it) }
}
