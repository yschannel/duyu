package app.ferry.core.network.stream

import app.ferry.core.network.ApiFailure
import app.ferry.core.network.model.ContractCodes
import app.ferry.core.network.model.SegmentResultDto
import app.ferry.core.network.model.UsageDto
import app.ferry.core.network.model.contractCode
import app.ferry.core.network.model.redacted

/**
 * `/v1/translate` 流里的一个结果，按到达顺序给出。
 *
 * 每次请求的事件以**恰好一个**终止事件结尾：[Done]、[MissingDone]、[Interrupted] 或 [Failed]。
 * 上层拿请求里的段落 id 和收到的 [Segment] / [SegmentError] 对账，就知道哪些段没有结果，不会静默丢段。
 * 事件里不带原文行内容，避免把用户原文带进日志（AGENTS.md 第 5 节隐私）。
 */
sealed interface TranslateEvent {
    /** 一段译文。 */
    data class Segment(val result: SegmentResultDto) : TranslateEvent

    /** 某段失败（如 `CONTENT_BLOCKED`），其余段落继续。`code` 原样保留，未知的码也不丢；toString 只原样打印契约码。 */
    data class SegmentError(val segmentId: String, val code: String) : TranslateEvent {
        override fun toString(): String =
            "SegmentError(segmentId=$segmentId, code=${contractCode(code, ContractCodes.ERROR_CODES)})"
    }

    /** 契约里没有的行类型：不中断、不丢弃，交给上层决定。[type] 是服务端给的自由字符串，toString 只给长度。 */
    data class Unknown(val type: String, val lineNumber: Int) : TranslateEvent {
        override fun toString(): String = "Unknown(type=${redacted(type)}, lineNumber=$lineNumber)"
    }

    /** 无法解析的行；能从中认出 `segment_id` 时带上，方便上层把那一段标为失败。 */
    data class Malformed(val lineNumber: Int, val segmentId: String?) : TranslateEvent

    /** 正常结束：服务端发出了 `done` 行。 */
    data class Done(val usage: UsageDto, val cachedSegments: Int) : TranslateEvent

    /** 流正常关闭，但没有 `done` 行。 */
    data object MissingDone : TranslateEvent

    /** 读到一半连接断开；[linesRead] 是断开前完整读到的行数。 */
    data class Interrupted(val linesRead: Int) : TranslateEvent

    /** 流开始之前请求就失败了（HTTP 错误码、没有令牌、连不上）。 */
    data class Failed(val failure: ApiFailure) : TranslateEvent
}
