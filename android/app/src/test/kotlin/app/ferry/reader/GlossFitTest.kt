package app.ferry.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-18b 转入的注释降级（本人 12/14 选：截断加"…"，挤不下就不画）：同一行注释总宽超过可用宽度时，
 * 先按同一上限截短较长的注释；上限小于"一个字 +…"时，从最右边起整条不画，直到放得下。结果不重叠、不出界。
 */
class GlossFitTest {
    private val gap = 4f

    private data class Case(
        val name: String,
        val slots: List<GlossSlot>,
        val width: Float,
        val expected: List<GlossFit?>
    )

    private val cases = listOf(
        Case(
            "放得下：不截断，位置与 placeGlosses 相同",
            listOf(GlossSlot(50f, 40f, minWidth = 15f), GlossSlot(70f, 40f, minWidth = 15f)),
            200f,
            listOf(GlossFit(30f, 40f), GlossFit(74f, 40f))
        ),
        Case(
            "窄屏单条超宽：截到整行宽，从左边界起",
            listOf(GlossSlot(60f, 300f, minWidth = 15f)),
            120f,
            listOf(GlossFit(0f, 120f))
        ),
        Case(
            "两条长译名挤一行：长的截短到同一上限，短的不动",
            listOf(GlossSlot(20f, 30f, minWidth = 15f), GlossSlot(80f, 200f, minWidth = 15f)),
            100f,
            listOf(GlossFit(0f, 30f), GlossFit(34f, 66f))
        ),
        Case(
            "大字号、密集：上限小于一个字 +… 时最右边的整条不画",
            List(4) { GlossSlot(10f + it * 20f, 60f, minWidth = 30f) },
            // 四条时上限 (98 - 12) / 4 < 30；去掉最右边一条后三条各 30、两处间距 4，恰好 98
            98f,
            listOf(GlossFit(0f, 30f), GlossFit(34f, 30f), GlossFit(68f, 30f), null)
        ),
        Case(
            "连一条都放不下（一个字 +… 比整行还宽）：都不画",
            listOf(GlossSlot(10f, 80f, minWidth = 50f)),
            40f,
            listOf(null)
        )
    )

    @Test
    fun `降级的表驱动用例`() {
        for (case in cases) assertEquals(case.name, case.expected, fitGlosses(case.slots, case.width, gap))
    }

    /** 不变式：任意输入下，画出来的注释不出 [0, 行宽]、互相之间至少隔 gap、宽度不超过原宽、不小于最小宽。 */
    @Test
    fun `随机的窄屏、大字号、密集长译名都不重叠、不出界`() {
        val random = java.util.Random(18)
        repeat(2000) { round ->
            val lineWidth = 80f + random.nextInt(900)
            val slots = List(1 + random.nextInt(12)) {
                val width = 10f + random.nextInt(400)
                GlossSlot(random.nextFloat() * lineWidth, width, minWidth = minOf(width, 8f + random.nextInt(40)))
            }
            val fits = fitGlosses(slots, lineWidth, gap)
            assertEquals(slots.size, fits.size)
            val drawn = fits.withIndex().filter { it.value != null }.sortedBy { it.value!!.left }
            for ((i, fit) in drawn) {
                val f = fit!!
                assertTrue("第 $round 轮出界：$f / $lineWidth", f.left >= 0f && f.left + f.width <= lineWidth + 0.01f)
                assertTrue("第 $round 轮宽度：$f / ${slots[i]}", f.width <= slots[i].width && f.width >= slots[i].minWidth)
            }
            drawn.zipWithNext().forEach { (a, b) ->
                assertTrue("第 $round 轮重叠：$a / $b", a.value!!.left + a.value!!.width + gap <= b.value!!.left + 0.01f)
            }
        }
    }
}
