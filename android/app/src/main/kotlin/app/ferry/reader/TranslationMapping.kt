package app.ferry.reader

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.Segment
import app.ferry.core.model.Sense
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.TermBinding
import app.ferry.core.model.TermUsage
import app.ferry.core.model.Translation
import app.ferry.core.network.model.BindingDto
import app.ferry.core.network.model.SegmentResultDto
import app.ferry.core.network.model.SuspectFlagDto
import app.ferry.core.network.model.TranslateSegmentDto
import app.ferry.importer.parseSuspectKind
import app.ferry.importer.toWire

/*
 * 翻译请求与结果的 DTO ↔ core/model 互转（backend-api.md 第 3 节）。DTO 用字符串，模型用枚举；
 * 认不出的疑点 kind 不猜：结果照样展示，但不落库（本人 12/9 决定，契约不改）。
 */

/** 段落 + 它的绑定 → 请求里的一段。[senseOf] 按 senseId 给出义项；缺义项时返回 null（数据不完整，不发）。 */
internal fun Segment.toTranslateDto(
    bindings: List<TermBinding>,
    senseOf: (TermBinding) -> Sense?
): TranslateSegmentDto? {
    val dtos = bindings.map { b ->
        val sense = senseOf(b) ?: return null
        BindingDto(
            termId = b.termId,
            source = text.substring(b.start, b.end),
            start = b.start,
            end = b.end,
            translation = sense.translation,
            authority = sense.authority.name,
            // 按 Float 的十进制写法发出：0.9f 发 0.9，而不是 0.8999999761581421
            confidence = b.confidence.toString().toDouble()
        )
    }
    return TranslateSegmentDto(id = id, text = text, role = role.toWire(), bindings = dtos)
}

/** 一段结果在客户端的两种去处。 */
internal sealed interface MappedResult {
    /** 全部疑点 kind 都认得：可以写缓存。 */
    data class Cacheable(val translation: Translation) : MappedResult {
        // Translation 是 core/model 的类型，默认 toString 会带出译文和术语译名
        override fun toString(): String = "Cacheable(segmentId=${translation.segmentId}, " +
            "fingerprint=${translation.bindingFingerprint}, text=${redacted(translation.text)}, " +
            "modelId=${translation.modelId}, promptVersion=${translation.promptVersion})"
    }

    /** 有认不出的疑点 kind：只在内存里展示。 */
    data class DisplayOnly(val ready: ParagraphTranslation.Ready) : MappedResult

    /** 不合契约（置信度越界、疑点区间越界等）：不展示、不写库。 */
    data object Invalid : MappedResult
}

/**
 * 结果 → [MappedResult]。合法性检查借用 TranslationEntity 的构造检查（与落库时同一套规则）：
 * 即使只在内存里展示，也先按已知部分检查一遍，越界的数据不给界面。
 */
internal fun SegmentResultDto.toMapped(fingerprint: String, sourceLength: Int, now: Long): MappedResult {
    // 先按原始 Double 检查：转 Float 会把 1.00000001 舍入成 1.0f、把 -1e-50 变成 -0.0f，越界值就混过去了
    if (confidence !in 0.0..1.0) return MappedResult.Invalid
    val knownFlags = flags.mapNotNull { f ->
        parseSuspectKind(f.kind)?.let {
            SuspectFlag(it, f.sourceStart, f.sourceEnd, f.targetStart, f.targetEnd, f.detail, f.alternatives)
        }
    }
    val translation = Translation(
        segmentId = segmentId,
        bindingFingerprint = fingerprint,
        text = text,
        termUsage = termUsage.map { TermUsage(it.termId, it.source, it.usedTranslation, it.matched) },
        flags = knownFlags,
        confidence = confidence.toFloat(),
        modelId = modelId,
        promptVersion = promptVersion,
        isOffline = false,
        createdAt = now
    )
    val valid = flags.all { it.isWithin(sourceLength, text.length) } && isStorable(translation)
    return when {
        !valid -> MappedResult.Invalid
        knownFlags.size == flags.size -> MappedResult.Cacheable(translation)
        else -> MappedResult.DisplayOnly(translation.toReady().copy(suspectCount = flags.size))
    }
}

/** 疑点区间落在原文 / 译文之内（UTF-16，左闭右开）；译文区间要么都给、要么都不给。 */
private fun SuspectFlagDto.isWithin(sourceLength: Int, targetLength: Int): Boolean {
    val sourceOk = sourceStart <= sourceEnd && sourceEnd <= sourceLength
    val start = targetStart
    val end = targetEnd
    val targetOk = when {
        start == null && end == null -> true
        start == null || end == null -> false
        else -> start <= end && end <= targetLength
    }
    return sourceOk && targetOk
}

private fun isStorable(translation: Translation): Boolean = try {
    translation.toEntity()
    true
} catch (@Suppress("SwallowedException") e: IllegalArgumentException) {
    // 异常消息可能带着译文片段，不往外传（AGENTS.md 第 5 节隐私）
    false
}

internal fun Translation.toReady() = ParagraphTranslation.Ready(
    text = text,
    modelId = modelId,
    promptVersion = promptVersion,
    suspectCount = flags.size,
    termUsage = termUsage
)
