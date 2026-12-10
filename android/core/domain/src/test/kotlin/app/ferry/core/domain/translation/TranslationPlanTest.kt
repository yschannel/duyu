package app.ferry.core.domain.translation

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * backend-api.md 第 3 节：每次最多 20 段，视口内段落优先单独发一次请求；
 * data-model.md 第 3 节：视口内立即请求，视口外滚动到时再请求（这里只预取视口之后紧挨着的一批）。
 */
class TranslationPlanTest {
    private val order = List(60) { "s$it" }

    private data class Case(
        val name: String,
        val needs: Set<String>,
        val visible: Set<String>,
        val expected: List<List<String>>
    )

    private fun ids(range: IntRange) = range.map { "s$it" }

    @Test
    fun `表驱动：视口内先成一批，其后 20 段的预取窗口里需要的再成一批`() {
        val cases = listOf(
            Case("全部需要", order.toSet(), ids(3..5).toSet(), listOf(ids(3..5), ids(6..25))),
            Case("视口内已有译文时只预取", order.toSet() - ids(3..5), ids(3..5).toSet(), listOf(ids(6..25))),
            // 预取窗口是视口之后的 20 段（不论需不需要），只请求窗口里需要的；窗口外的等滚到再说
            Case(
                "预取窗口固定 20 段，只发其中需要的",
                (ids(0..10) + ids(30..59)).toSet(),
                ids(0..1).toSet(),
                listOf(ids(0..1), ids(2..10))
            ),
            Case("窗口里都不需要时不预取", ids(0..1).toSet(), ids(0..1).toSet(), listOf(ids(0..1))),
            Case("视口在文末：没有可预取的", order.toSet(), ids(57..59).toSet(), listOf(ids(57..59))),
            Case("什么都不需要", emptySet(), ids(0..3).toSet(), emptyList()),
            Case("视口为空时不发请求", order.toSet(), emptySet(), emptyList()),
            Case(
                "视口内超过 20 段时按 20 切开",
                order.toSet(),
                ids(0..24).toSet(),
                listOf(ids(0..19), ids(20..24), ids(25..44))
            ),
            Case("视口不连续时按阅读顺序", order.toSet(), setOf("s9", "s2"), listOf(listOf("s2", "s9"), ids(10..29))),
            Case("不在文档里的视口 id 忽略", order.toSet(), setOf("x"), emptyList())
        )
        for (case in cases) {
            assertEquals(case.name, case.expected, planTranslationRequests(order, case.needs, case.visible))
        }
    }

    @Test
    fun `每批都不超过 20 段，且一段只出现一次`() {
        val plan = planTranslationRequests(order, order.toSet(), order.toSet())
        assertEquals(true, plan.all { it.size <= MAX_TRANSLATE_SEGMENTS })
        assertEquals(order, plan.flatten())
    }
}
