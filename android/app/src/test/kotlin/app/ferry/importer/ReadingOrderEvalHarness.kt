package app.ferry.importer

import android.graphics.Bitmap
import app.ferry.core.domain.pdf.SegmentationResult
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * 阅读顺序正确率的测量工具，平时跳过：只有设置了环境变量才运行，输出写到仓库外。
 * - FERRY_PDF_EVAL_SOURCE：本人提供的整本教材 PDF（不进仓库）
 * - FERRY_PDF_EVAL_OUT：输出目录（放在仓库外，如会话的 scratchpad）
 * - FERRY_PDF_EVAL_RANGES：可选，形如 `12-40,41-70`；不给时只导出书签和页数，用来挑章节页码
 * 每个范围切成一份章节 PDF，解析后把段落逐条写成 TSV（顺序、页码、角色、structurePath、原文），人工对照 PDF 判读；
 * 另把第一章首页渲染成纯图片 PDF，当作扫描件样本检查是否返回"暂不支持"。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadingOrderEvalHarness {
    private val source = System.getenv("FERRY_PDF_EVAL_SOURCE")
    private val out = System.getenv("FERRY_PDF_EVAL_OUT")
    private val ranges = System.getenv("FERRY_PDF_EVAL_RANGES")

    @Test
    fun exportSegmentsForManualReview() {
        assumeTrue("未设置 FERRY_PDF_EVAL_SOURCE / FERRY_PDF_EVAL_OUT，跳过", source != null && out != null)
        val outDir = File(out!!).apply { mkdirs() }
        val importer = PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication()))
        PDDocument.load(File(source!!)).use { book ->
            if (ranges.isNullOrBlank()) {
                writeOutline(book, File(outDir, "outline.txt"))
                return
            }
            ranges.split(',').map { it.trim() }.forEachIndexed { index, range ->
                val (from, to) = range.split('-').map { it.toInt() }
                val bytes = slice(book, from, to)
                File(outDir, "chapter-${index + 1}.pdf").writeBytes(bytes)
                writeSegments(
                    importer.parse(bytes, "eval", "eval-course").result,
                    File(outDir, "chapter-${index + 1}.tsv")
                )
                if (index == 0) writeScanSample(bytes, importer, outDir)
                writeRuns(bytes, File(outDir, "chapter-${index + 1}.runs.tsv"))
            }
        }
    }

    private fun writeOutline(book: PDDocument, file: File) {
        val lines = mutableListOf("pages\t${book.numberOfPages}")
        var item = book.documentCatalog.documentOutline?.firstChild
        while (item != null) {
            val page = item.findDestinationPage(book)?.let { book.pages.indexOf(it) + 1 }
            lines += "${item.title}\t$page"
            item = item.nextSibling
        }
        file.writeText(lines.joinToString("\n"))
    }

    private fun slice(book: PDDocument, from: Int, to: Int): ByteArray = PDDocument().use { chapter ->
        for (n in from..to) chapter.importPage(book.getPage(n - 1))
        ByteArrayOutputStream().also { chapter.save(it) }.toByteArray()
    }

    private fun writeSegments(result: SegmentationResult, file: File) {
        val text = when (result) {
            is SegmentationResult.Unsupported -> "UNSUPPORTED\t${result.reason}"
            is SegmentationResult.Parsed -> result.segments.joinToString("\n") {
                // 代码块的换行写成 ⏎，一个段落占一行
                listOf(it.order, it.page, it.role, it.structurePath, it.text.replace("\n", " ⏎ ")).joinToString("\t")
            }
        }
        file.writeText(text)
    }

    /** 调阈值用：每页的原始 run 坐标与字号，以及各页用到的字体名。 */
    private fun writeRuns(bytes: ByteArray, file: File) {
        val extraction = PdfTextExtractor(RuntimeEnvironment.getApplication()).extract(bytes)
        val pages = (extraction as? PdfExtraction.Pages)?.pages.orEmpty()
        val runs = pages.flatMap { page ->
            listOf("PAGE\t${page.number}\t${page.width}\t${page.height}") + page.runs.map {
                listOf(it.left, it.top, it.right, it.bottom, it.fontSize, it.bold, it.text).joinToString("\t")
            }
        }
        val fonts = PDDocument.load(bytes).use { doc ->
            doc.pages.flatMap { page -> page.resources.fontNames.map { page.resources.getFont(it)?.name.orEmpty() } }
                .distinct()
        }
        file.writeText((fonts.map { "FONT\t$it" } + runs).joinToString("\n"))
    }

    private fun writeScanSample(chapterBytes: ByteArray, importer: PdfImporter, outDir: File) {
        val scan = PDDocument.load(chapterBytes).use { chapter ->
            val image: Bitmap = PDFRenderer(chapter).renderImageWithDPI(0, SCAN_DPI)
            PDDocument().use { doc ->
                val page = PDPage(chapter.getPage(0).mediaBox)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { stream ->
                    stream.drawImage(
                        JPEGFactory.createFromImage(doc, image),
                        0f,
                        0f,
                        page.mediaBox.width,
                        page.mediaBox.height
                    )
                }
                ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
            }
        }
        File(outDir, "scan-sample.pdf").writeBytes(scan)
        writeSegments(importer.parse(scan, "eval", "eval-course").result, File(outDir, "scan-sample.tsv"))
    }

    private companion object {
        const val SCAN_DPI = 100f
    }
}
