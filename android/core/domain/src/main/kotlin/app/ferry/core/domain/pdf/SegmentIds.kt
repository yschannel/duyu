package app.ferry.core.domain.pdf

import java.security.MessageDigest

private const val SEGMENT_ID_LENGTH = 16

/** 字节的 SHA-256，十六进制小写（`Document.contentHash` 用的就是文件字节的这个值）。 */
fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * 合并连续空白、去首尾空白（data-model.md 第 1 节 normalizedText）。
 * 空白按 [Char.isWhitespace] 判断（含 U+00A0），连续空白合并为一个 U+0020，与 lemmaKey 同一口径（ADR-0003 D11）。
 */
fun normalizeWhitespace(text: String): String {
    val out = StringBuilder(text.length)
    var pendingSpace = false
    for (ch in text) {
        if (ch.isWhitespace()) {
            pendingSpace = out.isNotEmpty()
        } else {
            if (pendingSpace) out.append(' ')
            pendingSpace = false
            out.append(ch)
        }
    }
    return out.toString()
}

/** 段落 ID 的哈希输入：`"$parserVersion/$courseId/$contentHash/$structurePath/$normalizedText"`。 */
fun segmentIdInput(parserVersion: Int, courseId: String, contentHash: String, path: String, text: String): String =
    "$parserVersion/$courseId/$contentHash/$path/${normalizeWhitespace(text)}"

/** `Segment.id` = 哈希输入按 UTF-8 编码后的 SHA-256 十六进制的前 16 位（data-model.md 第 1 节）。 */
fun segmentId(parserVersion: Int, courseId: String, contentHash: String, path: String, text: String): String {
    val input = segmentIdInput(parserVersion, courseId, contentHash, path, text)
    return sha256Hex(input.toByteArray(Charsets.UTF_8)).take(SEGMENT_ID_LENGTH)
}
