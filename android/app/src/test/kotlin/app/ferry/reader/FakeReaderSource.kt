package app.ferry.reader

import app.ferry.core.model.SegmentRole

class FakeReaderSource(var paragraphs: List<ReaderParagraph>, private val title: String = "Chapter 6") :
    ReaderSource {
    override suspend fun title(docId: String): String = title

    override suspend fun load(docId: String): List<ReaderParagraph> = paragraphs
}

private const val SAMPLE_TEXT =
    "A binary heap is a complete binary tree that satisfies the heap property: " +
        "the key of every node is at least the key of its parent."

/** 测试与截图用的段落：每三段一段有译文、一段待翻译、一段还在分析术语（没有指纹、算不出渐隐层级）。 */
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
    ReaderParagraph(
        segmentId = "s$i",
        text = "$SAMPLE_TEXT ($i)",
        role = if (i == 0) SegmentRole.HEADING else SegmentRole.BODY,
        translation = translation,
        // 已抽取的段落才有未掌握术语数（渐隐模式靠它算层级）。不给指纹：用这组段落的测试不发翻译请求
        unmasteredTerms = if (translation == ParagraphTranslation.Analyzing) null else 0
    )
}
