package app.ferry.core.domain.pdf

/** 测试用的页面构造器：坐标单位 pt，原点在左上角，默认 US Letter 单栏版心 72–540。 */
class PageBuilder(private val number: Int) {
    private val runs = mutableListOf<TextRun>()

    /** 一行一个 run；width 为空时按"字数 × 字号 × 0.5"估算。测试 DSL 用具名参数和默认值，参数多一些更好读。 */
    @Suppress("LongParameterList")
    fun line(
        text: String,
        x: Float,
        y: Float,
        size: Float = BODY,
        bold: Boolean = false,
        width: Float? = null,
        mono: Boolean = false,
        font: String = ""
    ) {
        val w = width ?: (text.length * size * 0.5f)
        runs += TextRun(text, x, y, x + w, y + size, size, bold, mono, font)
    }

    /** 一行按单词拆成多个 run（模拟逐词输出的适配层），词距 3pt。 */
    fun wordLine(text: String, x: Float, y: Float, size: Float = BODY) {
        var cursor = x
        for (word in text.split(' ')) {
            val w = word.length * size * 0.5f
            runs += TextRun(word, cursor, y, cursor + w, y + size, size, false)
            cursor += w + 3f
        }
    }

    /**
     * 一个段落：除最后一行外都排满到 right，最后一行按字数估宽。返回下一行的 y。
     * indent 只作用于首行（LaTeX 默认的首行缩进分段）。
     */
    @Suppress("LongParameterList")
    fun paragraph(
        y: Float,
        vararg lines: String,
        x: Float = LEFT,
        right: Float = RIGHT,
        indent: Float = 0f,
        size: Float = BODY,
        bold: Boolean = false
    ): Float {
        var cursor = y
        lines.forEachIndexed { i, text ->
            val start = if (i == 0) x + indent else x
            val width = if (i < lines.lastIndex) right - start else null
            line(text, start, cursor, size, bold, width)
            cursor += size * LEADING
        }
        return cursor
    }

    /** 等宽代码行：每行一个 run，行距同正文。返回下一行的 y。 */
    fun code(y: Float, vararg lines: String, x: Float = LEFT + 20f): Float {
        var cursor = y
        for (text in lines) {
            line(text, x + (text.length - text.trimStart().length) * BODY * 0.5f, cursor, mono = true)
            cursor += BODY * LEADING
        }
        return cursor
    }

    fun build(): PdfPage = PdfPage(number, WIDTH, HEIGHT, runs.toList())

    companion object {
        const val WIDTH = 612f
        const val HEIGHT = 792f
        const val LEFT = 72f
        const val RIGHT = 540f
        const val BODY = 10f
        const val LEADING = 1.2f
    }
}

fun page(number: Int, block: PageBuilder.() -> Unit): PdfPage = PageBuilder(number).apply(block).build()

val testMeta = DocumentMeta(
    docId = "doc-1",
    courseId = "c0ffee00-0000-4000-8000-000000000001",
    contentHash = "c4dc8f7e6b5575ad406015241c2d4aa4a0174a081c6a484024a4d8771d45f2bd",
    parserVersion = PARSER_VERSION
)

fun parse(pages: List<PdfPage>, meta: DocumentMeta = testMeta) =
    (PdfSegmenter.segment(pages, meta) as SegmentationResult.Parsed).segments
