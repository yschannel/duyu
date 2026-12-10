package app.ferry.core.network

import app.ferry.core.network.StreamFixtureParsingTest.Companion.DONE_LINE
import app.ferry.core.network.stream.NdjsonStreamReader
import app.ferry.core.network.stream.TranslateEvent
import java.io.IOException
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFailureTest {
    private val fixtureLines = ApiFixtures.read("translate/stream.ndjson").lines().filter { it.isNotBlank() }

    private fun parse(ndjson: String) = NdjsonStreamReader.readAll(Buffer().writeUtf8(ndjson))

    @Test
    fun `缺少 done 行时以 MissingDone 结束，已到的段落照常给出`() {
        val events = parse(fixtureLines.take(2).joinToString("\n", postfix = "\n"))

        assertEquals(3, events.size)
        assertTrue(events[0] is TranslateEvent.Segment)
        assertTrue(events[1] is TranslateEvent.Segment)
        assertEquals(TranslateEvent.MissingDone, events[2])
    }

    @Test
    fun `空流也以 MissingDone 结束`() {
        assertEquals(listOf(TranslateEvent.MissingDone), parse(""))
    }

    @Test
    fun `格式错误的行给出 Malformed 并带上能认出的 segment_id，后面的行继续解析`() {
        val broken = "{\"type\":\"segment\",\"segment_id\":\"0f1e2d3c4b5a6978\",\"text\":\"缺了其余字段\"}"
        val notJson = "{\"type\":\"segment\",\"segment_id\":"
        val input = listOf(fixtureLines[0], broken, notJson, fixtureLines[2], fixtureLines[3])

        val events = parse(input.joinToString("\n"))

        assertTrue(events[0] is TranslateEvent.Segment)
        assertEquals(TranslateEvent.Malformed(lineNumber = 2, segmentId = "0f1e2d3c4b5a6978"), events[1])
        assertEquals(TranslateEvent.Malformed(lineNumber = 3, segmentId = null), events[2])
        assertTrue(events[3] is TranslateEvent.SegmentError)
        assertTrue(events[4] is TranslateEvent.Done)
    }

    @Test
    fun `没有 type 字段或不是对象的行也是 Malformed`() {
        val events = parse("[1,2]\n{\"segment_id\":\"x\"}\n\"text\"\n$DONE_LINE")

        assertEquals(TranslateEvent.Malformed(1, null), events[0])
        assertEquals(TranslateEvent.Malformed(2, "x"), events[1])
        assertEquals(TranslateEvent.Malformed(3, null), events[2])
        assertTrue(events[3] is TranslateEvent.Done)
    }

    @Test
    fun `空行跳过，不算错误`() {
        val events = parse("\n${fixtureLines[0]}\n\n$DONE_LINE\n\n")

        assertEquals(2, events.size)
        assertTrue(events[1] is TranslateEvent.Done)
    }

    @Test
    fun `流读到一半断开时以 Interrupted 结束，已到的段落照常给出`() {
        val prefix = fixtureLines[0] + "\n" + fixtureLines[1].take(30)
        val source = FailingSource(prefix).buffer()

        val events = NdjsonStreamReader.readAll(source)

        assertTrue(events[0] is TranslateEvent.Segment)
        assertEquals(TranslateEvent.Interrupted(linesRead = 1), events.last())
        assertEquals(2, events.size)
    }

    @Test
    fun `done 之后再断开，数据已经收全，仍以 Done 结束`() {
        val source = FailingSource(fixtureLines.joinToString("\n", postfix = "\n")).buffer()

        val events = NdjsonStreamReader.readAll(source)

        assertEquals(4, events.size)
        assertTrue(events.last() is TranslateEvent.Done)
    }

    @Test
    fun `done 之后还有内容时照常解析，Done 放在最后；重复的 done 记为 Malformed`() {
        val events = parse("$DONE_LINE\n${fixtureLines[2]}\n$DONE_LINE")

        assertTrue(events[0] is TranslateEvent.SegmentError)
        assertEquals(TranslateEvent.Malformed(3, null), events[1])
        assertTrue(events[2] is TranslateEvent.Done)
        assertEquals(3, events.size)
    }

    @Test
    fun `结尾没有换行的完整 done 行照常结束`() {
        val events = parse(fixtureLines.joinToString("\n"))

        assertEquals(4, events.size)
        assertTrue(events.last() is TranslateEvent.Done)
    }

    @Test
    fun `结尾是没有换行、写到一半的行：记为 Malformed，再以 MissingDone 结束`() {
        val events = parse(fixtureLines[0] + "\n" + fixtureLines[1].take(30))

        assertTrue(events[0] is TranslateEvent.Segment)
        assertEquals(TranslateEvent.Malformed(lineNumber = 2, segmentId = null), events[1])
        assertEquals(TranslateEvent.MissingDone, events[2])
        assertEquals(3, events.size)
    }

    @Test
    fun `行号按物理行数算，空行也计数`() {
        val events = parse("\n\n{\"type\":\"segment\"}\n\n{\"type\":\"progress\"}\n$DONE_LINE")

        assertEquals(TranslateEvent.Malformed(lineNumber = 3, segmentId = null), events[0])
        assertEquals(TranslateEvent.Unknown("progress", lineNumber = 5), events[1])
        assertTrue(events[2] is TranslateEvent.Done)
    }

    @Test
    fun `空行之后断开：Interrupted 的已读行数含空行`() {
        val source = FailingSource("\n\n" + fixtureLines[0] + "\n\n").buffer()

        val events = NdjsonStreamReader.readAll(source)

        assertTrue(events[0] is TranslateEvent.Segment)
        assertEquals(TranslateEvent.Interrupted(linesRead = 4), events.last())
    }

    /** 先给出 [content]，再读就抛 IOException，模拟连接中途断开。 */
    private class FailingSource(content: String) : Source {
        private val data = Buffer().writeUtf8(content)

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (data.size == 0L) throw IOException("connection reset")
            return data.read(sink, byteCount)
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }
}
