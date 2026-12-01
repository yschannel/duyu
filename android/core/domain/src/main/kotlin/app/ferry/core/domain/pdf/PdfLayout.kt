package app.ferry.core.domain.pdf

import app.ferry.core.model.Segment

/**
 * 解析规则版本（data-model.md 第 1 节，含义见 ADR-0004）：PdfBox-Android 版本、本包的阅读顺序启发式、
 * 文本清理、structurePath 规则任何一处改变输出，都要加 1。
 */
const val PARSER_VERSION = 1

/** Beta 0.1 只支持 50 页以内的 PDF（beta-0.1-scope.md F3）。 */
const val MAX_PAGES = 50

/**
 * 适配层交给本包的最小文本单位：一段连续、同字体的文字（通常是一个词或一行）。
 * 坐标单位 pt，原点在页面左上角，y 向下增大。
 */
data class TextRun(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val fontSize: Float,
    val bold: Boolean,
    /** 等宽字体（代码）。 */
    val monospace: Boolean = false,
    /** 字体名（去掉子集前缀），只用来比较"和正文是不是同一种字体"；拿不到时为空。 */
    val font: String = ""
)

/** 一页：number 从 1 开始；runs 的顺序不重要，阅读顺序由本包重新排。 */
data class PdfPage(val number: Int, val width: Float, val height: Float, val runs: List<TextRun>)

/** 计算段落 ID 所需的文档信息（data-model.md 第 1 节）。 */
data class DocumentMeta(val docId: String, val courseId: String, val contentHash: String, val parserVersion: Int)

sealed interface SegmentationResult {
    data class Parsed(val segments: List<Segment>) : SegmentationResult

    data class Unsupported(val reason: UnsupportedReason) : SegmentationResult
}

/** 暂不支持的原因：扫描件（无文本层）、超过 [MAX_PAGES] 页、加密、文件损坏或不是 PDF。 */
enum class UnsupportedReason { SCANNED, TOO_MANY_PAGES, ENCRYPTED, UNREADABLE }
