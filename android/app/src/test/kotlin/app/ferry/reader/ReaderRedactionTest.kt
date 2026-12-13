package app.ferry.reader

import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermUsage
import app.ferry.core.model.Translation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阅读页翻译相关类型的 toString 不能带出原文、译文和术语译名（AGENTS.md 第 5 节：日志不记录用户原文全文）。
 * core/model 的类型不在本 PR 范围内；这里只管 reader 包里持有它们的包装类型，以及 reader 自己的类型。
 */
class ReaderRedactionTest {
    private val sentinels = listOf("PRIVATE_SOURCE", "PRIVATE_TRANSLATION", "PRIVATE_TERM", "PRIVATE_PARAGRAPH")

    private val ready = ParagraphTranslation.Ready(
        text = "PRIVATE_TRANSLATION",
        modelId = "model-x",
        promptVersion = "translate.v1",
        suspectCount = 1,
        termUsage = listOf(TermUsage("t1", "PRIVATE_SOURCE", "PRIVATE_TERM", true))
    )

    private val translation = Translation(
        segmentId = "s0",
        bindingFingerprint = "fp",
        text = "PRIVATE_TRANSLATION",
        termUsage = listOf(TermUsage("t1", "PRIVATE_SOURCE", "PRIVATE_TERM", true)),
        flags = emptyList(),
        confidence = 0.9f,
        modelId = "model-x",
        promptVersion = "translate.v1",
        isOffline = false,
        createdAt = 0L
    )

    /**
     * 文档标题来自用户导入的文件名或 PDF 元数据，属于用户资料（T-16b 转入）。等长替换：只换标题内容、长度不变时，
     * toString 必须完全相同——说明输出里只剩长度，没有标题的任何字符。哨兵逐字符都不同。
     */
    @Test
    fun `ReaderState 的 toString 只给标题长度`() {
        val a = ReaderState(loading = false, title = "Chapter 6 · Heapsort", paragraphs = listOf(paragraph("s0")))
        val b = a.copy(title = "ZYXWVUT0S1RQPONMLKJI")
        assertEquals(a.title.length, b.title.length)
        assertTrue(a.title.indices.all { a.title[it] != b.title[it] })
        assertEquals(a.toString(), b.toString())
        assertFalse(a.toString(), "Heapsort" in a.toString())
        assertTrue("应保留锚点等非用户资料：$a", "anchorSegmentId" in a.toString())
    }

    private fun paragraph(id: String) = ReaderParagraph(id, "PRIVATE_PARAGRAPH", SegmentRole.BODY, ready, "fp")

    @Test
    fun `toString 不含原文、译文和术语译名，只保留标识与模型元数据`() {
        val cases = mapOf(
            "Ready" to ready,
            "Translated" to SegmentOutcome.Translated("s0", "fp", ready),
            "Cacheable" to MappedResult.Cacheable(translation),
            "DisplayOnly" to MappedResult.DisplayOnly(ready),
            "ReaderParagraph" to ReaderParagraph("s0", "PRIVATE_PARAGRAPH", SegmentRole.BODY, ready, "fp")
        )
        for ((name, value) in cases) {
            val printed = value.toString()
            val leaked = sentinels.filter { it in printed }
            assertTrue("$name 泄露了 $leaked：$printed", leaked.isEmpty())
            assertTrue("$name 应保留段落标识或模型 ID：$printed", "s0" in printed || "model-x" in printed)
        }
    }
}
