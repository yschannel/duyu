package app.ferry.core.domain.fade

import app.ferry.core.domain.fade.FadeLevel.L0_FULL
import app.ferry.core.domain.fade.FadeLevel.L1_TERMS_KEPT
import app.ferry.core.domain.fade.FadeLevel.L2_GLOSSED
import app.ferry.core.domain.fade.FadeLevel.L3_ORIGINAL
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * data-model.md 第 4 节 + 计划书 2.3 K4 规则表（自上而下，第一条命中即返回；本人 12/13 确认）：
 * 未掌握 0 且不复杂 → L3；未掌握 ≤ 2 → L2；未掌握 ≥ 3 且不复杂 → L1；其他 → L0。
 * "复杂"指 syntaxComplexity ≥ 0.5；Auto 下定义 / 定理段、冷启动（本课阅读 < 3 次）最多到 L1。
 */
class DecideFadeLevelTest {
    private data class Case(val name: String, val input: FadeInput, val expected: FadeLevel)

    private fun input(
        role: SegmentRole = SegmentRole.BODY,
        unmastered: Int = 0,
        complexity: Float = 0f,
        density: Density = Density.Auto,
        sessions: Int = 3
    ) = FadeInput(role, unmastered, complexity, density, sessions)

    private fun check(cases: List<Case>) {
        cases.forEach { assertEquals(it.name, it.expected, decideFadeLevel(it.input)) }
    }

    @Test
    fun `K4 规则表四行各有正例`() = check(
        listOf(
            Case("没有未掌握术语且不复杂 → L3", input(unmastered = 0, complexity = 0.1f), L3_ORIGINAL),
            Case("未掌握 1 个 → L2", input(unmastered = 1, complexity = 0.1f), L2_GLOSSED),
            Case("未掌握较多但不复杂 → L1", input(unmastered = 4, complexity = 0.1f), L1_TERMS_KEPT),
            Case("未掌握较多且复杂 → L0", input(unmastered = 4, complexity = 0.9f), L0_FULL)
        )
    )

    @Test
    fun `未掌握术语数边界 0 2 3`() = check(
        listOf(
            Case("0 个、不复杂", input(unmastered = 0), L3_ORIGINAL),
            Case("0 个、复杂：落到第二行", input(unmastered = 0, complexity = 1f), L2_GLOSSED),
            Case("2 个、不复杂", input(unmastered = 2), L2_GLOSSED),
            Case("2 个、复杂：第二行不看复杂度", input(unmastered = 2, complexity = 1f), L2_GLOSSED),
            Case("3 个、不复杂：较多从 3 算起", input(unmastered = 3), L1_TERMS_KEPT),
            Case("3 个、复杂", input(unmastered = 3, complexity = 1f), L0_FULL)
        )
    )

    @Test
    fun `复杂度阈值 0_5 两侧`() = check(
        listOf(
            Case("0 个、0.49 不复杂", input(unmastered = 0, complexity = 0.49f), L3_ORIGINAL),
            Case("0 个、0.5 复杂", input(unmastered = 0, complexity = 0.5f), L2_GLOSSED),
            Case("3 个、0.49 不复杂", input(unmastered = 3, complexity = 0.49f), L1_TERMS_KEPT),
            Case("3 个、0.5 复杂", input(unmastered = 3, complexity = 0.5f), L0_FULL)
        )
    )

    @Test
    fun `Auto 下定义和定理段最多到 L1，封顶不会抬高层级`() = check(
        listOf(SegmentRole.DEFINITION, SegmentRole.THEOREM).flatMap { role ->
            listOf(
                Case("$role 本该 L3", input(role = role), L1_TERMS_KEPT),
                Case("$role 本该 L2", input(role = role, unmastered = 1), L1_TERMS_KEPT),
                Case("$role 本该 L1", input(role = role, unmastered = 3), L1_TERMS_KEPT),
                Case("$role 本该 L0", input(role = role, unmastered = 3, complexity = 1f), L0_FULL)
            )
        }
    )

    @Test
    fun `其余角色走普通规则（含 CODE、FORMULA、HEADING）`() = check(
        (SegmentRole.entries - setOf(SegmentRole.DEFINITION, SegmentRole.THEOREM)).flatMap { role ->
            listOf(
                Case("$role L3", input(role = role), L3_ORIGINAL),
                Case("$role L0", input(role = role, unmastered = 3, complexity = 1f), L0_FULL)
            )
        }
    )

    @Test
    fun `冷启动：Auto 且本课阅读少于 3 次时最多到 L1`() = check(
        listOf(
            Case("2 次、本该 L3", input(sessions = 2), L1_TERMS_KEPT),
            Case("3 次、L3", input(sessions = 3), L3_ORIGINAL),
            Case("2 次、本该 L2", input(sessions = 2, unmastered = 2), L1_TERMS_KEPT),
            Case("3 次、L2", input(sessions = 3, unmastered = 2), L2_GLOSSED),
            Case("0 次、本该 L0 仍是 L0", input(sessions = 0, unmastered = 3, complexity = 1f), L0_FULL)
        )
    )

    @Test
    fun `冷启动：没有任何掌握记录时术语全按 UNSEEN 计`() {
        val noRecords = List<TermState?>(4) { null }
        assertEquals(4, countUnmasteredTerms(noRecords))
        val allUnseen = List(4) { TermState.UNSEEN }
        assertEquals(4, countUnmasteredTerms(allUnseen))
        val first = input(unmastered = countUnmasteredTerms(noRecords), sessions = 0)
        assertEquals(L1_TERMS_KEPT, decideFadeLevel(first))
        assertEquals(L0_FULL, decideFadeLevel(first.copy(syntaxComplexity = 1f)))
    }

    @Test
    fun `未掌握指 state 低于 FAMILIAR`() {
        val cases = listOf(
            listOf<TermState?>() to 0,
            listOf(null) to 1,
            listOf(TermState.UNSEEN) to 1,
            listOf(TermState.SEEN) to 1,
            listOf(TermState.KNOWN) to 1,
            listOf(TermState.FAMILIAR) to 0,
            listOf(TermState.USABLE) to 0,
            TermState.entries.toList() + null to 4
        )
        cases.forEach { (states, expected) -> assertEquals("$states", expected, countUnmasteredTerms(states)) }
    }

    @Test
    fun `Manual 一律采用用户选的层级，包括定义和定理段与冷启动`() = check(
        FadeLevel.entries.flatMap { level ->
            listOf(SegmentRole.BODY, SegmentRole.DEFINITION, SegmentRole.THEOREM).flatMap { role ->
                listOf(
                    Case("$role 选 $level、最难", input(role, 9, 1f, Density.Manual(level), 0), level),
                    Case("$role 选 $level、最易", input(role, 0, 0f, Density.Manual(level), 9), level)
                )
            }
        }
    )

    @Test
    fun `Tired 一律 L0`() = check(
        SegmentRole.entries.map { role ->
            Case("$role 最易也 L0", input(role, 0, 0f, Density.Tired, 9), L0_FULL)
        }
    )

    @Test
    fun `复杂度非法值：NaN 按复杂处理，越界照常比较`() = check(
        listOf(
            Case("0 个、NaN → 当复杂", input(complexity = Float.NaN), L2_GLOSSED),
            Case("3 个、NaN → 当复杂", input(unmastered = 3, complexity = Float.NaN), L0_FULL),
            Case("负值 → 不复杂", input(complexity = -1f), L3_ORIGINAL),
            Case("大于 1 → 复杂", input(complexity = 2f), L2_GLOSSED)
        )
    )

    @Test
    fun `计数为负是调用方的错，任何密度下都报错`() {
        listOf(Density.Auto, Density.Tired, Density.Manual(L3_ORIGINAL)).forEach { density ->
            assertThrows(IllegalArgumentException::class.java) {
                decideFadeLevel(input(unmastered = -1, density = density))
            }
            assertThrows(IllegalArgumentException::class.java) {
                decideFadeLevel(input(sessions = -1, density = density))
            }
        }
    }
}
