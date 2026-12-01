package app.ferry.importer

import android.content.Context
import android.util.Log
import app.ferry.core.domain.pdf.MAX_PAGES
import app.ferry.core.domain.pdf.PdfPage
import app.ferry.core.domain.pdf.TextRun
import app.ferry.core.domain.pdf.UnsupportedReason
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.IOException

/** 适配层的结果：拿到每页的文字，或者直接判定为暂不支持。 */
sealed interface PdfExtraction {
    data class Pages(val pages: List<PdfPage>) : PdfExtraction

    data class Unsupported(val reason: UnsupportedReason) : PdfExtraction
}

/**
 * PdfBox-Android 适配层：PDF 字节 → 每页带坐标、字号、粗细的 [TextRun]。阅读顺序等启发式都在 core:domain 里，这里只搬数据。
 * 加密文件、超页数、损坏文件直接返回 [PdfExtraction.Unsupported]，不抛异常。
 */
class PdfTextExtractor(context: Context) {
    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    fun extract(bytes: ByteArray): PdfExtraction = try {
        PDDocument.load(bytes).use { document -> extract(document) }
    } catch (_: InvalidPasswordException) {
        PdfExtraction.Unsupported(UnsupportedReason.ENCRYPTED)
    } catch (_: IOException) {
        PdfExtraction.Unsupported(UnsupportedReason.UNREADABLE)
    } catch (error: NoClassDefFoundError) {
        // BouncyCastle 已排除（ADR-0004）：需要它的加密方式在解密时找不到类；其他缺类是打包错误，照常抛出
        if (error.message.orEmpty().contains(BOUNCY_CASTLE)) {
            PdfExtraction.Unsupported(UnsupportedReason.ENCRYPTED)
        } else {
            throw error
        }
    } catch (@Suppress("TooGenericExceptionCaught") error: RuntimeException) {
        // 损坏的 PDF 会让 PdfBox 抛各种运行时异常（如页面 /B 写成整数时的 ClassCastException），一律按"无法读取"返回。
        // 适配层自己的编程错误也会落到这里，所以记下异常类名和出错位置方便排查；不记 message，免得带出原文
        Log.w(TAG, "PDF 解析失败：${error.javaClass.name} at ${error.stackTrace.firstOrNull()}")
        PdfExtraction.Unsupported(UnsupportedReason.UNREADABLE)
    }

    private fun extract(document: PDDocument): PdfExtraction = when {
        document.isEncrypted -> PdfExtraction.Unsupported(UnsupportedReason.ENCRYPTED)
        document.numberOfPages > MAX_PAGES -> PdfExtraction.Unsupported(UnsupportedReason.TOO_MANY_PAGES)
        else -> PdfExtraction.Pages(RunCollector().collect(document))
    }
}

private const val TAG = "PdfTextExtractor"
private const val BOUNCY_CASTLE = "org/bouncycastle"

// 同一个 run：字体相同、字号差不超过 0.1pt、基线差不超过 0.3 em、与前一个字的间隙不超过 0.25 em
private const val SIZE_TOLERANCE = 0.1f
private const val BASELINE_EM = 0.3f
private const val GAP_EM = 0.25f

// 字形高度拿不到时按 0.7 em 估算（大写字母高度）
private const val FALLBACK_HEIGHT_EM = 0.7f

// 按字体名判断粗细和等宽（子集前缀如 `ABCDEF+` 不影响匹配）。kpfonts 的粗体叫 `Kp-Medium`，CM 系列粗体是 CMBX；
// 等宽：kpfonts 的 `Tt-Kp-*`、CM 的 CMTT、cm-super 的 SFTT，以及常见的 Courier / Mono / Consolas
private val BOLD_FONT = Regex("""bold|black|heavy|semibold|demi|medium|CMBX|CMB\d""", RegexOption.IGNORE_CASE)
private val MONO_FONT = Regex("""(^|[+\-])Tt-|CMTT|SFTT|courier|mono|consolas|typewriter""", RegexOption.IGNORE_CASE)

/** 借 PDFTextStripper 的解析拿到逐字坐标（它已去掉伪粗体的重复字形），按字体与间隙切成 run。 */
private class RunCollector : PDFTextStripper() {
    private val collected = mutableMapOf<Int, List<TextRun>>()
    private var runs = mutableListOf<TextRun>()

    init {
        sortByPosition = false
    }

    /**
     * 每一页都返回一个 [PdfPage]：PDFTextStripper 对没有内容流（/Contents）的页不回调 startPage / endPage，
     * 这些页按空页补上，页数和页码才与文档一致。
     */
    fun collect(document: PDDocument): List<PdfPage> {
        collected.clear()
        getText(document)
        return document.pages.mapIndexed { index, page ->
            val number = index + 1
            PdfPage(number, page.cropBox.width, page.cropBox.height, collected[number].orEmpty())
        }
    }

    override fun startPage(page: PDPage) {
        runs = mutableListOf()
    }

    override fun endPage(page: PDPage) {
        collected[currentPageNo] = runs.toList()
    }

    override fun writeString(text: String, textPositions: List<TextPosition>) {
        var current = mutableListOf<TextPosition>()
        for (glyph in textPositions) {
            val blank = glyph.unicode.isNullOrBlank()
            if (current.isNotEmpty() && (blank || !continues(current.last(), glyph))) {
                runs += toRun(current)
                current = mutableListOf()
            }
            if (!blank) current += glyph
        }
        if (current.isNotEmpty()) runs += toRun(current)
    }

    private fun continues(prev: TextPosition, next: TextPosition): Boolean {
        val size = prev.fontSizeInPt
        val sameFont = prev.font?.name == next.font?.name && kotlin.math.abs(size - next.fontSizeInPt) <= SIZE_TOLERANCE
        val sameBaseline = kotlin.math.abs(prev.yDirAdj - next.yDirAdj) <= BASELINE_EM * size
        val gap = next.xDirAdj - (prev.xDirAdj + prev.widthDirAdj)
        // 间隙两头都要限制：内容流里先画右边再画左边时间隙是很大的负数，不能当成同一个 run
        return sameFont && sameBaseline && gap in -GAP_EM * size..GAP_EM * size
    }

    private fun toRun(glyphs: List<TextPosition>): TextRun {
        val size = glyphs.first().fontSizeInPt
        val baseline = glyphs.maxOf { it.yDirAdj }
        val height = glyphs.maxOf { it.heightDir }.takeIf { it > 0f } ?: (FALLBACK_HEIGHT_EM * size)
        val fontName = glyphs.first().font?.name.orEmpty()
        return TextRun(
            text = glyphs.joinToString("") { it.unicode },
            left = glyphs.minOf { it.xDirAdj },
            top = baseline - height,
            right = glyphs.maxOf { it.xDirAdj + it.widthDirAdj },
            bottom = baseline,
            fontSize = size,
            bold = BOLD_FONT.containsMatchIn(fontName),
            monospace = MONO_FONT.containsMatchIn(fontName),
            font = fontName.substringAfter('+')
        )
    }
}
