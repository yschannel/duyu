package app.ferry.term

import app.ferry.core.model.SegmentRole
import app.ferry.reader.ParagraphTranslation
import app.ferry.reader.ReaderParagraph
import app.ferry.reader.TermSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 出处：本文档里该术语按阅读顺序第一次出现的绑定（本人 12/13 决定），原句从段落原文里按句末标点切出。 */
class TermOccurrenceTest {
    private fun paragraph(id: String, page: Int, text: String, vararg spans: TermSpan) =
        ReaderParagraph(id, text, SegmentRole.BODY, ParagraphTranslation.Pending, page = page, terms = spans.toList())

    @Test
    fun firstOccurrenceFollowsReadingOrderNotTheTappedParagraph() {
        val paragraphs = listOf(
            paragraph("s0", 1, "Intro."),
            paragraph("s1", 2, "A heap is a tree. Heaps are fast.", TermSpan("heap", 2, 6), TermSpan("heap", 18, 23)),
            paragraph("s2", 3, "Use a heap.", TermSpan("heap", 6, 10))
        )
        assertEquals(TermSourceRef("s1", 2, "A heap is a tree."), firstOccurrence(paragraphs, "heap"))
    }

    @Test
    fun earliestSpanInsideTheParagraphWinsEvenIfListedLater() {
        val paragraphs = listOf(
            paragraph("s0", 4, "Heaps first. Then a heap.", TermSpan("heap", 20, 24), TermSpan("heap", 0, 5))
        )
        assertEquals("Heaps first.", firstOccurrence(paragraphs, "heap")?.sentence)
    }

    @Test
    fun termWithoutBindingInThisDocumentHasNoSource() {
        val paragraphs = listOf(paragraph("s0", 1, "A tree.", TermSpan("tree", 2, 6)))
        assertNull(firstOccurrence(paragraphs, "heap"))
    }

    @Test
    fun outOfRangeSpanIsSkipped() {
        val paragraphs = listOf(
            paragraph("s0", 1, "Short.", TermSpan("heap", 3, 99)),
            paragraph("s1", 2, "A heap.", TermSpan("heap", 2, 6))
        )
        assertEquals("s1", firstOccurrence(paragraphs, "heap")?.segmentId)
    }

    @Test
    fun sentenceAroundTable() {
        // 文本, 术语起止, 期望原句
        val cases = listOf(
            Triple("A heap is a tree. Heaps are fast.", 18 to 23, "Heaps are fast."),
            Triple("A heap is a tree. Heaps are fast.", 2 to 6, "A heap is a tree."),
            Triple("No terminator here", 3 to 7, "No terminator here"),
            Triple("Pi is 3.14 and a heap holds it. Next!", 17 to 21, "Pi is 3.14 and a heap holds it."),
            Triple("Is it a heap? Yes it is.", 8 to 12, "Is it a heap?"),
            Triple("堆是一种树。Heap 可以排序。", 6 to 10, "Heap 可以排序。"),
            Triple("  Leading space. A heap here  ", 19 to 23, "A heap here")
        )
        for ((text, range, expected) in cases) {
            assertEquals(text, expected, sentenceAround(text, range.first, range.second))
        }
    }
}
