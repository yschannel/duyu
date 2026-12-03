package app.ferry.core.network.stream

import app.ferry.core.network.FerryJson
import app.ferry.core.network.model.DoneDto
import app.ferry.core.network.model.SegmentErrorDto
import app.ferry.core.network.model.SegmentResultDto
import java.io.IOException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.BufferedSource

/**
 * 把 `/v1/translate` 的 NDJSON 流逐行解析成 [TranslateEvent]（backend-api.md 第 3 节）。
 *
 * - 每读到一行就给出一个事件，顺序与流一致；空行跳过；
 * - 坏行给出 [TranslateEvent.Malformed] 后继续读后面的行；
 * - `done` 行记下来，读到流尾再作为最后一个事件给出，保证终止事件只有一个、且总在最后；
 *   `done` 之后又出现的 `done` 记为坏行；
 * - 流尾没有 `done` → [TranslateEvent.MissingDone]；读的过程中抛 [IOException] →
 *   已经收到 `done` 时仍以 [TranslateEvent.Done] 结束，否则 [TranslateEvent.Interrupted]。
 */
object NdjsonStreamReader {
    private const val TYPE_SEGMENT = "segment"
    private const val TYPE_SEGMENT_ERROR = "segment_error"
    private const val TYPE_DONE = "done"

    fun read(source: BufferedSource): Sequence<TranslateEvent> = sequence {
        var lineNumber = 0
        var done: TranslateEvent.Done? = null
        val interrupted = try {
            // generateSequence 在 readUtf8Line 返回 null（流正常结束）时停下；读的过程中断开会抛 IOException
            for (line in generateSequence { source.readUtf8Line() }) {
                lineNumber++
                if (line.isNotBlank()) {
                    val event = decodeLine(line, lineNumber)
                    when {
                        event !is TranslateEvent.Done -> yield(event)
                        done == null -> done = event
                        else -> yield(TranslateEvent.Malformed(lineNumber, segmentId = null))
                    }
                }
            }
            false
        } catch (@Suppress("SwallowedException") e: IOException) {
            // 故意转成类型化结果：断开由终止事件 Interrupted 表达，异常本身不往外传
            true
        }
        yield(done ?: if (interrupted) TranslateEvent.Interrupted(lineNumber) else TranslateEvent.MissingDone)
    }

    fun readAll(source: BufferedSource): List<TranslateEvent> = read(source).toList()

    /** 解析一行；任何解析失败都变成 [TranslateEvent.Malformed]，不抛异常，也不把行内容带出去。 */
    fun decodeLine(line: String, lineNumber: Int): TranslateEvent {
        val obj = orNullOnSerializationError { FerryJson.parseToJsonElement(line) } as? JsonObject
            ?: return TranslateEvent.Malformed(lineNumber, segmentId = null)
        val segmentId = obj.stringField("segment_id")
        val malformed = TranslateEvent.Malformed(lineNumber, segmentId)
        return when (val type = obj.stringField("type")) {
            null -> malformed
            TYPE_SEGMENT -> obj.decodeOrNull(SegmentResultDto.serializer())
                ?.let { TranslateEvent.Segment(it) } ?: malformed
            TYPE_SEGMENT_ERROR -> obj.decodeOrNull(SegmentErrorDto.serializer())
                ?.let { TranslateEvent.SegmentError(it.segmentId, it.code) } ?: malformed
            TYPE_DONE -> obj.decodeOrNull(DoneDto.serializer())
                ?.let { TranslateEvent.Done(it.usage, it.cachedSegments) } ?: malformed
            else -> TranslateEvent.Unknown(type, lineNumber)
        }
    }

    private fun JsonObject.stringField(name: String): String? =
        (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun <T> JsonElement.decodeOrNull(strategy: DeserializationStrategy<T>): T? =
        orNullOnSerializationError { FerryJson.decodeFromJsonElement(strategy, this) }

    /**
     * 不是 JSON、缺字段、类型不符、偏移不是整数写法等都返回 null，由调用方变成 Malformed。
     * 异常信息里带有行内容（可能是用户原文），所以故意不往外传（AGENTS.md 第 5 节隐私）。
     */
    private inline fun <T> orNullOnSerializationError(block: () -> T): T? = try {
        block()
    } catch (@Suppress("SwallowedException") e: SerializationException) {
        null
    }
}
