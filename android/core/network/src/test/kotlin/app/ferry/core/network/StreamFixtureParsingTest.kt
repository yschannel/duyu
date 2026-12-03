package app.ferry.core.network

import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StreamFixtureParsingTest {
    private fun parse(ndjson: String): List<TranslateEvent> = NdjsonStreamReader.readAll(Buffer().writeUtf8(ndjson))

    @Test
    fun `stream ndjson 按输入顺序解析成 segment、segment_error、done`() {
        val events = parse(ApiFixtures.read("translate/stream.ndjson"))

        assertEquals(4, events.size)
        val first = events[0] as TranslateEvent.Segment
        val second = events[1] as TranslateEvent.Segment
        val error = events[2] as TranslateEvent.SegmentError
        val done = events[3] as TranslateEvent.Done
        assertEquals("a1b2c3d4e5f60718", first.result.segmentId)
        assertEquals("〔模拟译文〕A binary heap is a complete binary tree.", first.result.text)
        assertEquals(listOf("t_19", "t_20"), first.result.termUsage.map { it.termId })
        assertEquals(0.9, first.result.confidence, 0.0)
        assertEquals("mock", first.result.modelId)
        assertEquals("translate.mock", first.result.promptVersion)
        assertEquals("0f1e2d3c4b5a6978", second.result.segmentId)
        assertEquals("9a8b7c6d5e4f3021", error.segmentId)
        assertEquals("CONTENT_BLOCKED", error.code)
        assertEquals(0, done.cachedSegments)
    }

    @Test
    fun `stream-with-flags 解析出两种疑点形状和 matched false`() {
        val events = parse(ApiFixtures.read("translate/stream-with-flags.ndjson"))

        val segment = events[0] as TranslateEvent.Segment
        val (lowConfidence, mismatch) = segment.result.flags
        assertEquals("LOW_CONFIDENCE_TERM", lowConfidence.kind)
        assertEquals(39, lowConfidence.sourceStart)
        assertEquals(42, lowConfidence.sourceEnd)
        assertNull(lowConfidence.targetStart)
        assertNull(lowConfidence.targetEnd)
        assertEquals(listOf("键", "密钥"), lowConfidence.alternatives)
        assertEquals("TERM_MISMATCH", mismatch.kind)
        assertEquals(18, mismatch.targetStart)
        assertEquals(21, mismatch.targetEnd)
        assertFalse(segment.result.termUsage[1].matched)
        assertEquals("关键字", segment.result.termUsage[1].usedTranslation)
        val done = events[1] as TranslateEvent.Done
        assertEquals(812, done.usage.inputTokens)
        assertEquals(240, done.usage.outputTokens)
        assertEquals(1, done.cachedSegments)
    }

    @Test
    fun `未知的疑点 kind 原样保留，客户端照样能展示`() {
        val line = ApiFixtures.read("translate/stream-with-flags.ndjson").lines().first()
            .replace("\"TERM_MISMATCH\"", "\"SOME_FUTURE_KIND\"")

        val events = parse(line + "\n" + DONE_LINE)

        val segment = events[0] as TranslateEvent.Segment
        assertEquals("SOME_FUTURE_KIND", segment.result.flags[1].kind)
        assertEquals(TranslateEvent.Done::class, events[1]::class)
    }

    @Test
    fun `未知的行 type 给出 Unknown 事件，不丢弃也不中断`() {
        val events = parse("{\"type\":\"progress\",\"percent\":50}\n$DONE_LINE")

        assertEquals(TranslateEvent.Unknown(type = "progress", lineNumber = 1), events[0])
        assertEquals(TranslateEvent.Done::class, events[1]::class)
    }

    companion object {
        const val DONE_LINE =
            "{\"type\":\"done\",\"usage\":{\"input_tokens\":1,\"output_tokens\":2},\"cached_segments\":0}"
    }
}
