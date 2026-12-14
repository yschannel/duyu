package app.ferry.reader

import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import org.junit.Assert.assertEquals
import org.junit.Test

/** 右侧层级条（第 4 节）与顶部"这一屏 N 段里 M 段读原文"（第 2 节、第 7 节第 7 条）。 */
class FadeOverviewTest {
    private fun p(id: String, level: FadeLevel?, role: SegmentRole = SegmentRole.BODY) = ReaderParagraph(
        segmentId = id,
        text = id,
        role = role,
        translation = if (level == null) ParagraphTranslation.Analyzing else ParagraphTranslation.Pending,
        unmasteredTerms = if (level == null) null else 0,
        fadeLevel = level
    )

    private val chapter = listOf(
        p("h", FadeLevel.L0_FULL, SegmentRole.HEADING),
        p("a", FadeLevel.L0_FULL),
        p("b", FadeLevel.L1_TERMS_KEPT),
        p("c", FadeLevel.L2_GLOSSED),
        p("d", FadeLevel.L3_ORIGINAL),
        p("code", FadeLevel.L3_ORIGINAL, SegmentRole.CODE),
        p("f", FadeLevel.L2_GLOSSED, SegmentRole.FORMULA),
        p("pending", null)
    )

    @Test
    fun `层级条一格一段：按层级上色，未抽取画斜纹，标题代码公式另算`() {
        assertEquals(
            listOf(
                LevelBarCell.ORIGINAL_ONLY,
                LevelBarCell.L0,
                LevelBarCell.L1,
                LevelBarCell.L2,
                LevelBarCell.L3,
                LevelBarCell.ORIGINAL_ONLY,
                LevelBarCell.ORIGINAL_ONLY,
                LevelBarCell.UNEXTRACTED
            ),
            levelBarCells(chapter)
        )
    }

    private data class CountCase(val name: String, val visible: List<Int>, val expected: FadeCount)

    @Test
    fun `顶部计数：N 只数能算出层级的正文段，M 是其中的 L2 和 L3`() {
        val cases = listOf(
            CountCase("整章混排：标题、代码、公式、未抽取都不算", chapter.indices.toList(), FadeCount(4, 2)),
            CountCase("只看到前三段", listOf(0, 1, 2), FadeCount(2, 0)),
            CountCase("滚动后看到后半", listOf(3, 4, 5, 6, 7), FadeCount(2, 2)),
            CountCase("视口里没有正文段", listOf(0, 5, 7), FadeCount(0, 0)),
            CountCase("越界的下标忽略", listOf(4, 99), FadeCount(1, 1))
        )
        for (case in cases) assertEquals(case.name, case.expected, fadeCount(chapter, case.visible))
    }
}
