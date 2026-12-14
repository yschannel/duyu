package app.ferry.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/** L2 注音的摆放（t-18-fade-ui.md 第 3、9 节）：注释比单词宽时不压到同一行的其他注释，也不出左右边界。 */
class GlossLayoutTest {
    private data class Case(val name: String, val slots: List<GlossSlot>, val width: Float, val lefts: List<Float>)

    private val gap = 4f

    private val cases = listOf(
        Case("一个注释：中心对准单词", listOf(GlossSlot(center = 50f, width = 20f)), 200f, listOf(40f)),
        Case("贴左边：不出左边界", listOf(GlossSlot(5f, 30f)), 200f, listOf(0f)),
        Case("贴右边：不出右边界", listOf(GlossSlot(195f, 30f)), 200f, listOf(170f)),
        Case(
            "两个注释比单词宽、互相挤：后一个往右让出间距",
            listOf(GlossSlot(50f, 40f), GlossSlot(70f, 40f)),
            200f,
            listOf(30f, 74f)
        ),
        Case(
            "按输入顺序返回：输入里后一个在左边也照样避让",
            listOf(GlossSlot(70f, 40f), GlossSlot(50f, 40f)),
            200f,
            listOf(74f, 30f)
        ),
        Case(
            "挤到右边界：整组往左推回",
            listOf(GlossSlot(170f, 40f), GlossSlot(190f, 40f)),
            200f,
            listOf(116f, 160f)
        ),
        Case(
            "离得够远：各自居中，不动",
            listOf(GlossSlot(30f, 20f), GlossSlot(120f, 20f)),
            200f,
            listOf(20f, 110f)
        ),
        Case(
            "一行里放不下：从左边界起依次排，不出现负坐标",
            listOf(GlossSlot(10f, 60f), GlossSlot(20f, 60f)),
            100f,
            listOf(0f, 40f)
        )
    )

    @Test
    fun `同一行的注释不互相重叠、不出边界`() {
        for (case in cases) {
            assertEquals(case.name, case.lefts, placeGlosses(case.slots, case.width, gap))
        }
    }

    @Test
    fun `读屏文字把注释接在术语后面`() {
        val text = "let it sift up until heap order holds"
        val spans = listOf(
            TermSpan("t2", 21, 31, gloss = "堆序"),
            TermSpan("t1", 7, 14, gloss = "上滤"),
            TermSpan("t3", 32, 37)
        )
        assertEquals("let it sift up（上滤） until heap order（堆序） holds", glossedDescription(text, spans))
    }

    @Test
    fun `越界或空的区间不加注释`() {
        val spans = listOf(TermSpan("t1", 3, 3, gloss = "空"), TermSpan("t2", 2, 99, gloss = "越界"))
        assertEquals("abcdef", glossedDescription("abcdef", spans))
    }
}
