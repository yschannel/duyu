package app.ferry.importer

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.ByteArrayOutputStream

/** 一行测试文字：PDF 坐标系里 y 从页面底边往上量。 */
data class PdfLine(val text: String, val x: Float, val y: Float, val size: Float = 10f, val bold: Boolean = false)

/** 测试用 PDF 生成器：内容全是自拟的句子，不含版权内容、学校名称或真实姓名。 */
object TestPdfs {
    /** lines 为空的页不建内容流（页面字典里没有 /Contents）；corruptBeads 把第一页的 /B 写成整数（损坏的文章线索）。 */
    fun textPdf(pages: List<List<PdfLine>>, password: String? = null, corruptBeads: Boolean = false): ByteArray =
        PDDocument().use { document ->
            pages.forEach { addTextPage(document, it) }
            if (corruptBeads) document.getPage(0).cosObject.setInt(COSName.B, 1)
            if (password != null) {
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                document.protect(policy)
            }
            save(document)
        }

    private fun addTextPage(document: PDDocument, lines: List<PdfLine>) {
        val page = PDPage(PDRectangle.LETTER)
        document.addPage(page)
        if (lines.isEmpty()) return
        PDPageContentStream(document, page).use { stream -> lines.forEach { writeLine(stream, it) } }
    }

    private fun writeLine(stream: PDPageContentStream, line: PdfLine) {
        val font: PDFont = if (line.bold) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA
        stream.beginText()
        stream.setFont(font, line.size)
        stream.newLineAtOffset(line.x, line.y)
        stream.showText(line.text)
        stream.endText()
    }

    /** 没有文本层的页面：只有图形（模拟扫描件的"整页是图片"）。 */
    fun imageOnlyPdf(pageCount: Int): ByteArray = PDDocument().use { document ->
        repeat(pageCount) {
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document, page).use { stream ->
                stream.addRect(72f, 72f, 468f, 648f)
                stream.fill()
            }
        }
        save(document)
    }

    private fun save(document: PDDocument): ByteArray = ByteArrayOutputStream().also { document.save(it) }.toByteArray()

    /** 一页自拟正文：标题 + 两段，供"有文本层"的用例使用。 */
    fun samplePage(title: String): List<PdfLine> = listOf(
        PdfLine(title, 72f, 700f, size = 16f, bold = true),
        PdfLine("Arrays store elements in contiguous memory so that", 72f, 660f),
        PdfLine("indexing takes constant time.", 72f, 648f),
        PdfLine("Linked lists trade that speed for cheap insertion.", 87f, 636f)
    )
}
