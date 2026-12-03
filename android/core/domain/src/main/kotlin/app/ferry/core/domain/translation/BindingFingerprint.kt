package app.ferry.core.domain.translation

import app.ferry.core.domain.pdf.sha256Hex
import app.ferry.core.model.TermBinding

/** data-model.md 第 3 节的常量；服务端（backend-api.md 第 3 节）用同一个值，要改必须同时改两份契约。 */
const val LOW_CONFIDENCE_THRESHOLD = 0.6f

private const val FINGERPRINT_LENGTH = 16

/**
 * 段落的 `bindingFingerprint`（data-model.md 第 3 节）：段落内全部绑定按 start 排序后，
 * 拼接 `"$start-$end:$termId=$senseId:$band"`，取 UTF-8 编码的 SHA-256 十六进制小写前 16 位。
 * band 是 L（confidence < [LOW_CONFIDENCE_THRESHOLD]）或 H。start 相同时按 end 排，
 * 与 `TermBindingDao.getBySegment` 的顺序一致（绑定主键是 (segmentId, start, end)，不会完全相同）。
 *
 * 只有已抽取的段落（termsExtractedAt != null）才该算指纹；未抽取时空集合只表示"还没准备好"。
 */
fun bindingFingerprint(bindings: List<TermBinding>): String {
    val input = bindings
        .sortedWith(compareBy({ it.start }, { it.end }))
        .joinToString("") { b -> "${b.start}-${b.end}:${b.termId}=${b.senseId}:${band(b.confidence)}" }
    return sha256Hex(input.toByteArray(Charsets.UTF_8)).take(FINGERPRINT_LENGTH)
}

private fun band(confidence: Float): Char = if (confidence < LOW_CONFIDENCE_THRESHOLD) 'L' else 'H'
