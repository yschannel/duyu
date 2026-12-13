package app.ferry.core.domain.fade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 句法复杂度（本人 12/13 确认）：0.6 × 句长分 + 0.4 × 从句分。
 * 句长分 = clamp((每句平均词数 − 10) / 20, 0, 1)；从句分 = clamp(每句平均从句标记数 / 3, 0, 1)。
 * 公式、变量名（含数字或符号、单个字母、驼峰）、数学函数名不算词。
 */
class SyntaxComplexityTest {
    private data class Case(val name: String, val text: String, val expected: Float)

    private val thirtyWords = "The algorithm visits every node in the graph exactly once and records the distance " +
        "from the source vertex to each node it reaches during the breadth first search procedure today."

    private val cases = listOf(
        Case("空串", "", 0f),
        Case("只有空白", "  \n\t ", 0f),
        Case("短句：单个字母的冠词不计，3 词", "A heap is a tree.", 0f),
        Case("长句：30 词、无从句", thirtyWords, 0.6f),
        Case("长句超过 30 词时句长分封顶", "$thirtyWords $thirtyWords".replace("today. The", "today and the"), 0.6f),
        Case(
            "多从句：14 词、when / because / which",
            "We stop when the queue is empty, because every vertex which remains is unreachable.",
            0.6f * 0.2f + 0.4f
        ),
        Case(
            "从句分封顶：21 词、5 个标记（大小写不敏感）",
            "If the key is smaller, which happens when the parent that we compare is larger, " +
                "we swap because the order breaks.",
            0.6f * 0.55f + 0.4f
        ),
        Case(
            "分号断句并计一个从句标记：3 句 10 词",
            "We push the node. We pop it; then we stop.",
            0.4f * (1f / 9f)
        ),
        Case("只有公式", "x_i = a_{i-1} + 2n; f(x) = O(n log n).", 0f),
        Case("只有公式（无标点）", "T(n) = 2T(n/2) + Θ(n)", 0f),
        Case(
            "代码里没有空白跟随的分号不断句、不计标记",
            "We loop for(i=0;i<n;i++) over every element of the array once.",
            0f
        ),
        Case(
            "缩写里的句点会断句（已知的启发式误差）",
            "See e.g. the heap, which grows.",
            0.4f * (1f / 2f / 3f)
        )
    )

    @Test
    fun `表驱动：短句、长句、多从句、空串、只有公式`() {
        cases.forEach { assertEquals(it.name, it.expected, syntaxComplexity(it.text), 1e-4f) }
    }

    @Test
    fun `公式和变量名不参与计数`() {
        val withFormula = "The cost T(n) = O(n log n) of each step x_i is bounded by the height h_max " +
            "of heapSize + 1 nodes."
        val plain = "The cost of each step is bounded by the height of nodes."
        assertEquals(syntaxComplexity(plain), syntaxComplexity(withFormula), 0f)
        // 12 词：句长分 (12 − 10) / 20；若公式 token 也计数，两者不会相等
        assertEquals(0.6f * (2f / 20f), syntaxComplexity(plain), 1e-4f)
    }

    @Test
    fun `结果总在 0 到 1 之间`() {
        val extreme = List(200) { "which" }.joinToString(" ")
        (cases.map { it.text } + extreme).forEach {
            val value = syntaxComplexity(it)
            assertTrue("$value", value in 0f..1f)
        }
        assertEquals(1f, syntaxComplexity(extreme), 1e-4f)
    }
}
