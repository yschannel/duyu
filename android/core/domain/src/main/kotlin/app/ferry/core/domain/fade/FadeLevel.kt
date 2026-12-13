package app.ferry.core.domain.fade

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermState

/**
 * data-model.md 第 4 节：决定一段显示到哪一层所需的全部输入。
 * [unmasteredTermCount] 是 state < FAMILIAR 的术语数（见 [countUnmasteredTerms]）；
 * [syntaxComplexity] 取 0..1（见 [app.ferry.core.domain.fade.syntaxComplexity]）；
 * [sessionsReadInCourse] 用于冷启动：前 3 次偏保守。
 */
data class FadeInput(
    val role: SegmentRole,
    val unmasteredTermCount: Int,
    val syntaxComplexity: Float,
    val density: Density,
    val sessionsReadInCourse: Int
)

sealed interface Density {
    data object Auto : Density
    data class Manual(val level: FadeLevel) : Density
    data object Tired : Density // "今天累了"：一律 L0
}

/** 从 L0（全文翻译）到 L3（纯原文），序号越大翻译退得越多。 */
enum class FadeLevel { L0_FULL, L1_TERMS_KEPT, L2_GLOSSED, L3_ORIGINAL }

/** K4"未掌握术语较多"从这个数起（本人 12/13 确认：规则表第二行已收走 ≤ 2）。 */
const val MANY_UNMASTERED_TERMS = 3

/** 本课阅读次数少于这个数时，Auto 最多到 L1（data-model.md 第 4 节冷启动）。 */
const val COLD_START_SESSIONS = 3

/** syntaxComplexity 达到这个值算"句子复杂"（本人 12/13 确认）。 */
const val COMPLEX_SYNTAX_THRESHOLD = 0.5f

/** Auto 下最多到 L1 的段落角色。K4 的"实验步骤"在 SegmentRole 里没有对应项，暂不处理。 */
private val CAPPED_ROLES = setOf(SegmentRole.DEFINITION, SegmentRole.THEOREM)

/**
 * data-model.md 第 4 节：Tired 一律 L0；Manual 一律用用户选的层级（包括定义、定理段）；
 * Auto 按 K4 规则表，再对定义 / 定理段和冷启动封顶到 L1（封顶只往下压，不会抬高）。
 * 计数为负是调用方的错，直接报错；复杂度为 NaN 时按"复杂"处理，宁可多给翻译（准确优先）。
 */
fun decideFadeLevel(input: FadeInput): FadeLevel {
    require(input.unmasteredTermCount >= 0) { "unmasteredTermCount < 0" }
    require(input.sessionsReadInCourse >= 0) { "sessionsReadInCourse < 0" }
    return when (val density = input.density) {
        Density.Tired -> FadeLevel.L0_FULL
        is Density.Manual -> density.level
        Density.Auto -> autoLevel(input)
    }
}

private fun autoLevel(input: FadeInput): FadeLevel {
    val byRules = ruleTableLevel(input.unmasteredTermCount, isComplex(input.syntaxComplexity))
    val capped = input.role in CAPPED_ROLES || input.sessionsReadInCourse < COLD_START_SESSIONS
    return if (capped) minOf(byRules, FadeLevel.L1_TERMS_KEPT) else byRules
}

/** 计划书 2.3 K4 规则表，自上而下第一条命中即返回。 */
private fun ruleTableLevel(unmastered: Int, complex: Boolean): FadeLevel = when {
    unmastered == 0 && !complex -> FadeLevel.L3_ORIGINAL
    unmastered < MANY_UNMASTERED_TERMS -> FadeLevel.L2_GLOSSED
    !complex -> FadeLevel.L1_TERMS_KEPT
    else -> FadeLevel.L0_FULL
}

private fun isComplex(complexity: Float): Boolean = complexity.isNaN() || complexity >= COMPLEX_SYNTAX_THRESHOLD

/**
 * 一段里未掌握的术语数：state 低于 FAMILIAR 的都算（UNSEEN、SEEN、KNOWN）。
 * null 表示这个术语还没有 Mastery 记录，按 UNSEEN 计（data-model.md 第 4 节冷启动）。
 */
fun countUnmasteredTerms(states: Iterable<TermState?>): Int =
    states.count { (it ?: TermState.UNSEEN) < TermState.FAMILIAR }
