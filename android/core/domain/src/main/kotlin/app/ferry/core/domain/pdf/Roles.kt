package app.ferry.core.domain.pdf

import app.ferry.core.model.SegmentRole
import kotlin.math.roundToInt

// 标题：字号至少是正文的 1.15 倍，或"粗体 + 章节编号"；最多 2 行、120 字，至少含 2 个字母
private const val HEADING_SIZE_RATIO = 1.15f
private const val MAX_HEADING_LINES = 2
private const val MAX_HEADING_CHARS = 120
private const val MIN_HEADING_LETTERS = 2

// 公式判定：少于 3 个至少含两个字母的词
private const val MIN_PROSE_WORDS = 3
private const val MIN_WORD_LETTERS = 2

private val NUMBERED_HEADING = Regex("""^(\d{1,2}(?:\.\d{1,2}){0,3})\.?\s+\S""")
private val CHAPTER_HEADING = Regex("""^(Chapter|CHAPTER|Part|PART)\s+\d+""")
private val CHAPTER_ONLY = Regex("""^(Chapter|CHAPTER|Part|PART)\s+\d+$""")
private val CAPTION = Regex("""^(Figure|Fig\.|Table|Listing|Algorithm)\s+\d""")
private val THEOREM = Regex("""^(Theorem|Lemma|Corollary|Proposition)\s+\d""")
private val DEFINITION = Regex("""^Definition\s+\d""")

/**
 * 段落角色。识别标题、脚注、代码（等宽字体）、定理与定义（以 `Theorem 3.1`、`Definition 2` 这类编号开头）、图注、列表项，
 * 短小且含数学符号的行是公式（FORMULA），其余一律 BODY。
 */
internal fun classify(block: Block, text: String, body: BodyStyle): SegmentRole = when {
    block.footnote -> SegmentRole.FOOTNOTE
    isCode(block.lines) -> SegmentRole.CODE
    isHeading(block, text, body) -> SegmentRole.HEADING
    THEOREM.containsMatchIn(text) -> SegmentRole.THEOREM
    DEFINITION.containsMatchIn(text) -> SegmentRole.DEFINITION
    CAPTION.containsMatchIn(text) -> SegmentRole.CAPTION
    startsListItem(text) -> SegmentRole.LIST_ITEM
    isFormula(text) -> SegmentRole.FORMULA
    else -> SegmentRole.BODY
}

/**
 * 公式（含公式被逐行拆开后的碎片、图里的标注）：不足 3 个"单词"（至少两个字母的词），并且含数学符号或一个单词都没有。
 * `as required.` 这类没有数学符号的短句仍是正文。T-15 不翻译 FORMULA（产品红线：公式和变量名不翻译）。
 */
private fun isFormula(text: String): Boolean {
    val words = text.split(' ').count { word -> word.count { it.isLetter() } >= MIN_WORD_LETTERS }
    val math = text.any { Character.getType(it) == Character.MATH_SYMBOL.toInt() }
    return words < MIN_PROSE_WORDS && (math || words == 0)
}

/** 正文的字号和字体（字数最多的那种）。 */
internal data class BodyStyle(val size: Float, val font: String)

/** 标题：字号明显大于正文；或者带章节编号、不以句点结尾，并且加粗或换了一种字体（不少教材的小节标题用无衬线体、字号同正文）。 */
private fun isHeading(block: Block, text: String, body: BodyStyle): Boolean {
    val shortEnough = block.lines.size <= MAX_HEADING_LINES &&
        text.length <= MAX_HEADING_CHARS &&
        text.count { it.isLetter() } >= MIN_HEADING_LETTERS
    val first = block.lines.first()
    val large = first.fontSize >= HEADING_SIZE_RATIO * body.size
    val otherFace = first.font.isNotEmpty() && first.font != body.font
    val numbered = numberedLevel(text) != null && !text.endsWith('.')
    return shortEnough && (large || (numbered && (first.bold || otherFace)))
}

private val LABELED_BLOCK = Regex(
    """^(Theorem|Lemma|Corollary|Proposition|Definition|Figure|Fig\.|Table|Listing|Algorithm)\s+\d+(\.\d+)*[.:]"""
)

/** 以 `Theorem 3.1.`、`Figure 3.1:` 这类"标签 + 编号 + 句点或冒号"开头的行一定是新段落；正文里的交叉引用后面不会紧跟这两个标点。 */
internal fun startsLabeledBlock(text: String): Boolean = LABELED_BLOCK.containsMatchIn(text.trimStart())

/** 只有 `Chapter 3` 这样的编号、没有章名的标题：章名通常单独排在下一行，要和下一个标题合并。 */
internal fun isChapterNumberOnly(text: String): Boolean = CHAPTER_ONLY.matches(text)

/** 编号定级：`Chapter 3` 和 `3` 是 1 级，`3.2` 是 2 级，`3.2.1` 是 3 级；没有编号返回 null。 */
private fun numberedLevel(text: String): Int? = if (CHAPTER_HEADING.containsMatchIn(text)) {
    1
} else {
    NUMBERED_HEADING.find(text)?.groupValues?.get(1)?.split('.')?.size
}

/**
 * 给每个标题定级：有编号按编号；没编号按字号排名，全书最大的无编号标题字号是 1 级，其余是 2 级。
 * 返回与 headings 一一对应的级别。
 */
internal fun headingLevels(headings: List<Pair<String, Float>>): List<Int> {
    val unnumberedSizes = headings.filter { numberedLevel(it.first) == null }
        .map { sizeKey(it.second) }
    val largest = unnumberedSizes.maxOrNull()
    return headings.map { (text, size) ->
        numberedLevel(text) ?: if (sizeKey(size) == largest) 1 else 2
    }
}

private fun sizeKey(size: Float): Int = (size * 2).roundToInt()

/**
 * structurePath（data-model.md 第 1 节，形如 `ch3/sec2/p5`）：1 级标题开新的 ch，2 级及更深的标题开新的 sec，
 * 每个段落（含标题本身）在当前 ch/sec 内从 p1 开始计数。编号用计数器，不用书里印的编号。
 */
internal class StructurePaths {
    private var chapter = 0
    private var section = 0
    private var paragraph = 0

    fun next(headingLevel: Int?): String {
        when {
            headingLevel == null -> Unit
            headingLevel <= 1 -> {
                chapter++
                section = 0
                paragraph = 0
            }
            else -> {
                section++
                paragraph = 0
            }
        }
        paragraph++
        return "ch$chapter/sec$section/p$paragraph"
    }
}
