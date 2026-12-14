package app.ferry.reader

import app.ferry.core.domain.fade.COLD_START_SESSIONS
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeInput
import app.ferry.core.domain.fade.decideFadeLevel
import app.ferry.core.domain.fade.syntaxComplexity
import app.ferry.core.model.SegmentRole

/** 本课阅读次数在 T-18d（#93）落地前固定为 0：Auto 一直处于冷启动，最多到 L1（t-18-fade-ui.md 第 7 节第 6 条）。 */
internal const val SESSIONS_READ_BEFORE_T18D = 0

/** 渐隐模式下标题、代码、公式段一律显示原文，不请求翻译、不做 L1 替换（第 3 节）。 */
internal val ORIGINAL_ONLY_ROLES = setOf(SegmentRole.HEADING, SegmentRole.CODE, SegmentRole.FORMULA)

/**
 * 给每段填上渐隐层级。层级只来自 decideFadeLevel（android/AGENTS.md），这里只准备三个输入：
 * 未掌握术语数来自 ReaderSource，复杂度 = syntaxComplexity(原文)，阅读次数见 [SESSIONS_READ_BEFORE_T18D]。
 * 复杂度只取决于原文，按段落 id 缓存（段落原文导入后不变），每次发布状态不必重算。
 * [sessionsRead] 只有测试（自动档混排截图）会传别的值；ReaderViewModel 用默认值。
 */
internal class FadeLevels(private val sessionsRead: Int = SESSIONS_READ_BEFORE_T18D) {
    private val complexity = mutableMapOf<String, Float>()

    /** 冷启动：自动档最多到 L1（decideFadeLevel 里同一个阈值），滑杆下方据此显示提示。 */
    val coldStart: Boolean get() = sessionsRead < COLD_START_SESSIONS

    fun apply(paragraphs: List<ReaderParagraph>, density: Density): List<ReaderParagraph> = paragraphs.map { p ->
        val unmastered = p.unmasteredTerms ?: return@map p.copy(fadeLevel = null)
        val input = FadeInput(
            role = p.role,
            unmasteredTermCount = unmastered,
            syntaxComplexity = complexity.getOrPut(p.segmentId) { syntaxComplexity(p.text) },
            density = density,
            sessionsReadInCourse = sessionsRead
        )
        p.copy(fadeLevel = decideFadeLevel(input))
    }
}
