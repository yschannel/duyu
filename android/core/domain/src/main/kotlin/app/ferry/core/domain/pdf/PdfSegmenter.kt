package app.ferry.core.domain.pdf

import app.ferry.core.model.BBox
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole

// 一页至少有 10 个非空白字符才算有文本层；有文本层的页不到一半就当作扫描件
private const val MIN_TEXT_CHARS = 10

/** 定好角色的段落。 */
private data class Item(val block: Block, val text: String, val role: SegmentRole)

/**
 * 端侧 PDF 解析的纯 Kotlin 部分：输入适配层给出的带坐标与字号的文字，输出按阅读顺序排好的 [Segment]。
 * 步骤：分行与分栏 → 去页眉页脚 → 切段（脚注挪到正文之后）→ 定角色、合并章号与章名、丢掉图内的纯数字碎片
 * → 标题层级 → structurePath 与段落 ID。
 */
object PdfSegmenter {
    fun segment(pages: List<PdfPage>, meta: DocumentMeta): SegmentationResult = when {
        pages.size > MAX_PAGES -> SegmentationResult.Unsupported(UnsupportedReason.TOO_MANY_PAGES)
        looksScanned(pages) -> SegmentationResult.Unsupported(UnsupportedReason.SCANNED)
        else -> SegmentationResult.Parsed(toSegments(mergeChapterTitles(items(pages)), meta))
    }

    /** 不丢任何原文：图里的纯数字标注、公式碎片都留下，角色记为 FORMULA（不翻译）。 */
    private fun items(pages: List<PdfPage>): List<Item> {
        val laidOut = pages.map { PageLines(it, buildLines(it)) }
        val allLines = laidOut.flatMap { it.lines }
        val body = BodyStyle(bodyFontSize(allLines), bodyFont(allLines))
        val content = stripFurniture(laidOut, body.size)
        val words = vocabulary(allLines)
        return orderBlocks(content, body.size)
            .map { block -> paragraphText(block.lines, words).let { Item(block, it, classify(block, it, body)) } }
            .filter { it.text.isNotEmpty() }
    }

    private fun looksScanned(pages: List<PdfPage>): Boolean {
        val textPages = pages.count { page ->
            page.runs.sumOf { run -> run.text.count { !it.isWhitespace() } } >= MIN_TEXT_CHARS
        }
        return textPages == 0 || textPages * 2 < pages.size
    }

    /** `Chapter 3` 后面紧跟章名标题时合成一个标题：`Chapter 3 Hash Tables`。 */
    private fun mergeChapterTitles(items: List<Item>): List<Item> {
        val out = mutableListOf<Item>()
        for (item in items) {
            val last = out.lastOrNull()
            if (last != null && isChapterNumberHeading(last) && item.role == SegmentRole.HEADING) {
                out[out.lastIndex] =
                    Item(Block(last.block.lines + item.block.lines, false), "${last.text} ${item.text}", last.role)
            } else {
                out += item
            }
        }
        return out
    }

    private fun isChapterNumberHeading(item: Item): Boolean =
        item.role == SegmentRole.HEADING && isChapterNumberOnly(item.text)

    private fun toSegments(items: List<Item>, meta: DocumentMeta): List<Segment> {
        val headingIndexes = items.indices.filter { items[it].role == SegmentRole.HEADING }
        val levels = headingIndexes.zip(
            headingLevels(headingIndexes.map { items[it].text to items[it].block.lines.last().fontSize })
        ).toMap()
        val paths = StructurePaths()
        return items.mapIndexed { index, item ->
            val path = paths.next(levels[index])
            Segment(
                id = segmentId(meta.parserVersion, meta.courseId, meta.contentHash, path, item.text),
                docId = meta.docId,
                order = index,
                structurePath = path,
                role = item.role,
                text = item.text,
                page = item.block.lines.first().page,
                bbox = bboxOnFirstPage(item.block.lines),
                termsExtractedAt = null
            )
        }
    }

    /** 段落在起始页上的外接矩形（跨页段落只取第一页那部分，`Segment.page` 也是起始页）。 */
    private fun bboxOnFirstPage(lines: List<Line>): BBox {
        val onFirst = lines.filter { it.page == lines.first().page }
        return BBox(
            onFirst.minOf {
                it.left
            },
            onFirst.minOf { it.top },
            onFirst.maxOf { it.right },
            onFirst.maxOf { it.bottom }
        )
    }
}
