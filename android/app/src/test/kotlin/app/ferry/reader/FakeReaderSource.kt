package app.ferry.reader

import app.ferry.core.model.SegmentRole

class FakeReaderSource(private val paragraphs: List<ReaderParagraph>, private val title: String = "Chapter 6") :
    ReaderSource {
    override suspend fun title(docId: String): String = title

    override suspend fun load(docId: String): List<ReaderParagraph> = paragraphs
}

private const val SAMPLE_TEXT =
    "A binary heap is a complete binary tree that satisfies the heap property: " +
        "the key of every node is at least the key of its parent."

/** 测试与截图用的段落：每三段一段有译文、一段待翻译、一段还在分析术语。 */
fun sampleParagraphs(count: Int): List<ReaderParagraph> = List(count) { i ->
    val translation = when (i % 3) {
        0 -> ParagraphTranslation.Ready(
            text = "二叉堆是满足堆性质的完全二叉树：每个结点的键都不小于其父结点的键。（第 $i 段）",
            modelId = "deepseek-chat",
            promptVersion = "translate.v1",
            suspectCount = if (i == 3) 1 else 0
        )
        1 -> ParagraphTranslation.Pending
        else -> ParagraphTranslation.Analyzing
    }
    ReaderParagraph("s$i", "$SAMPLE_TEXT ($i)", if (i == 0) SegmentRole.HEADING else SegmentRole.BODY, translation)
}
