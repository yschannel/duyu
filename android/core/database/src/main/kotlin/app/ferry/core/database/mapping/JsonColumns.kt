package app.ferry.core.database.mapping

import app.ferry.core.database.entity.requireConfidence
import app.ferry.core.database.entity.requireRange
import app.ferry.core.database.entity.requireSpan
import app.ferry.core.model.BindingChange
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermUsage
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 五个 JSON 列的编码（data-model.md 第 6 节）。存储格式由这里的 DTO 固定，
 * 和领域模型分开：改领域模型的字段名不会让已存的数据悄悄读不出来。
 * 解码严格：未知字段、未知枚举值直接抛异常，不静默丢数据。
 */
object JsonColumns {
    private val json = Json { encodeDefaults = true }
    private val strings = ListSerializer(String.serializer())
    private val usages = ListSerializer(TermUsageJson.serializer())
    private val flags = ListSerializer(SuspectFlagJson.serializer())
    private val changes = ListSerializer(BindingChangeJson.serializer())

    fun encodeStrings(value: List<String>): String = json.encodeToString(strings, value)

    fun decodeStrings(text: String): List<String> = json.decodeFromString(strings, text)

    fun encodeTermUsage(value: List<TermUsage>): String =
        json.encodeToString(usages, value.map { TermUsageJson(it.termId, it.source, it.usedTranslation, it.matched) })

    fun decodeTermUsage(text: String): List<TermUsage> =
        json.decodeFromString(usages, text).map { TermUsage(it.termId, it.source, it.usedTranslation, it.matched) }

    fun encodeFlags(value: List<SuspectFlag>): String = json.encodeToString(
        flags,
        value.map {
            SuspectFlagJson(
                it.kind.name,
                it.sourceStart,
                it.sourceEnd,
                it.targetStart,
                it.targetEnd,
                it.detail,
                it.alternatives
            )
        }
    )

    fun decodeFlags(text: String): List<SuspectFlag> = json.decodeFromString(flags, text).map {
        SuspectFlag(
            SuspectKind.valueOf(it.kind),
            it.sourceStart,
            it.sourceEnd,
            it.targetStart,
            it.targetEnd,
            it.detail,
            it.alternatives
        )
    }

    fun encodeChanges(value: List<BindingChange>): String = json.encodeToString(
        changes,
        value.map {
            BindingChangeJson(
                it.segmentId,
                it.start,
                it.end,
                it.beforeSenseId,
                it.afterSenseId,
                it.beforeConfidence,
                it.afterConfidence
            )
        }
    )

    fun decodeChanges(text: String): List<BindingChange> = json.decodeFromString(changes, text).map {
        BindingChange(
            it.segmentId,
            it.start,
            it.end,
            it.beforeSenseId,
            it.afterSenseId,
            it.beforeConfidence,
            it.afterConfidence
        )
    }
}

@Serializable
private data class TermUsageJson(
    val termId: String,
    val source: String,
    val usedTranslation: String,
    val matched: Boolean
)

@Serializable
private data class SuspectFlagJson(
    val kind: String,
    val sourceStart: Int,
    val sourceEnd: Int,
    val targetStart: Int?,
    val targetEnd: Int?,
    val detail: String,
    val alternatives: List<String>
) {
    // 译文偏移：都为空或都有值（本人确认）；空区间的含义留给 T-21
    init {
        requireSpan(sourceStart, sourceEnd, "flag source")
        require((targetStart == null) == (targetEnd == null)) { "target range must be all null or all set" }
        if (targetStart != null && targetEnd != null) requireSpan(targetStart, targetEnd, "flag target")
    }
}

@Serializable
private data class BindingChangeJson(
    val segmentId: String,
    val start: Int,
    val end: Int,
    val beforeSenseId: String,
    val afterSenseId: String,
    val beforeConfidence: Float,
    val afterConfidence: Float
) {
    // 撤销时按它还原绑定的置信度：与 TermBindingEntity 同一约束，写入和读回都检查
    init {
        requireRange(start, end, "change range")
        requireConfidence(beforeConfidence, "beforeConfidence")
        requireConfidence(afterConfidence, "afterConfidence")
    }
}
