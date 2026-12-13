package app.ferry.core.domain.fade

/** 平均句长不超过这么多词时，句长分为 0。 */
private const val SHORT_SENTENCE_WORDS = 10f

/** 平均句长达到这么多词时，句长分为 1。 */
private const val LONG_SENTENCE_WORDS = 30f

/** 每句平均从句标记达到这个数时，从句分为 1。 */
private const val MARKERS_FOR_MAX = 3f

private const val LENGTH_WEIGHT = 0.6f
private const val CLAUSE_WEIGHT = 0.4f

/**
 * 空白：Java 正则的 `\s` 只认 ASCII 空白，另加 `\p{Z}`（U+00A0 不换行空格、U+202F、U+3000、U+2028 等），
 * 否则不换行空格连起来的长句会被当成一个词（Codex 第 1 轮 P1-2）。
 */
private const val SPACE = "[\\s\\p{Z}]+"

/** 句末标点（含分号）后跟空白就断句；代码里 `i<n;i++` 这类不跟空白的分号不断。 */
private val SENTENCE_BREAK = Regex("(?<=[.!?;])$SPACE")

/** 分词：空白之外，破折号（U+2012–U+2015）和省略号也把两个词分开（tree—the、node…and）。 */
private val WORD_BREAK = Regex("[\\s\\p{Z}\\u2012-\\u2015\\u2026]+")

/**
 * token 两端剥掉的是 Unicode 标点类别（破折号、括号、各国引号、省略号、†、§ 等）里的字符，
 * 按类别判断而不是列清单：第 2 轮查出清单漏了 —、…、「」，同类问题连续两轮，改为根因处理。
 * 例外 [MATH_MARKS]：它们也属标点类别，但在 token 边上表示公式或代码（`\pi`、`_i`、`#include`），不剥，
 * 让这个 token 不算词（Codex 第 1 轮 P1-1）。`$`、`^`、`=`、`+` 属符号类别，本来就不剥。
 */
private val EDGE_PUNCTUATION_CATEGORIES = setOf(
    CharCategory.DASH_PUNCTUATION,
    CharCategory.START_PUNCTUATION,
    CharCategory.END_PUNCTUATION,
    CharCategory.INITIAL_QUOTE_PUNCTUATION,
    CharCategory.FINAL_QUOTE_PUNCTUATION,
    CharCategory.OTHER_PUNCTUATION,
    CharCategory.CONNECTOR_PUNCTUATION
)
private const val MATH_MARKS = "\\_/#&@"

private fun isEdgePunctuation(c: Char): Boolean = c.category in EDGE_PUNCTUATION_CATEGORIES && c !in MATH_MARKS

/** 小写紧跟大写的是驼峰变量名（heapSize），不算词。 */
private val CAMEL_CASE = Regex("\\p{Ll}\\p{Lu}")

private val MATH_FUNCTIONS = setOf(
    "log", "ln", "lg", "exp", "sin", "cos", "tan", "max", "min", "mod", "det", "lim", "sup", "inf", "gcd"
)

private val CLAUSE_WORDS = setOf(
    "which", "who", "whom", "whose", "where", "when", "while", "whereas", "although", "though",
    "because", "since", "unless", "if", "whether", "that"
)

/**
 * 英文常用虚词（含 [CLAUSE_WORDS]）。正文句子几乎都有，公式片段几乎没有：多字母变量（AB、Δx、FF）
 * 能冒充单词，却不会凭空带出虚词（Codex 第 3 轮，本人 12/13 选方案 A）。
 * 不收单字母的 a、I：它们也是最常见的变量名（AB = a + b），Codex 第 4 轮 P1-2。
 */
private val FUNCTION_WORDS = CLAUSE_WORDS + setOf(
    "the", "an", "is", "are", "was", "were", "be", "been", "being", "of", "to", "in", "on", "at", "by",
    "for", "with", "from", "as", "and", "or", "but", "not", "no", "it", "its", "this", "these", "those",
    "we", "you", "they", "he", "she", "our", "their", "has", "have", "had", "do", "does", "can",
    "may", "must", "will", "would", "should", "there", "each", "every", "all", "any", "then", "so", "than",
    "into", "such"
)

/** 撇号形式的导数、二阶导数等（′ ″ ‴ ⁗），属 Po 类，单看类别判不出是数学记号。 */
private const val PRIMES = "′″‴⁗"

/** 数学记号：Sm 类（= + − < ≤ → ∑ …）、^、$、撇号、数字、[MATH_MARKS]。 */
private fun isMathSign(c: Char): Boolean =
    c.category == CharCategory.MATH_SYMBOL || c in "^$" || c in PRIMES || c.isDigit() || c in MATH_MARKS

/** 疑似公式：含数学记号、且一个英文虚词都没有（Δx′ = 0.、0–FF.、AB + BC = AD.，也包括无虚词带引用编号的正文）。 */
private fun looksLikeFormula(piece: String, tokens: List<String>): Boolean =
    piece.any(::isMathSign) && tokens.none { it.lowercase() in FUNCTION_WORDS }

/**
 * 句法复杂度启发式（data-model.md 第 4 节"句长 + 从句标记"，公式与阈值本人 12/13 确认），返回 0..1：
 * 0.6 × clamp((每句平均词数 − 10) / 20) + 0.4 × clamp(每句平均从句标记数 / 3)。
 * 从句标记是 [CLAUSE_WORDS] 里的词（不分大小写），以及句末的分号。
 * 公式和变量名不计数：含数字或数学符号的 token、单个字母（含 x-y）、驼峰写法、常见数学函数名都不算词；
 * 没有词的片段不算一句，所以只有公式的段落得 0。
 *
 * 公式片段（方案 A，本人 12/13 选定）：疑似公式（[looksLikeFormula]）且不足 10 词的片段，单独成句会拉低平均句长。
 * 分别按"全部当正文"和"丢掉这些片段"算分，取较大的那个：公式识别只能让分数上升或不变，误判永远偏向多给翻译
 * （Codex 第 4 轮 P1-1：无虚词、带 [3] 的正文长句曾被整句丢掉）。
 */
fun syntaxComplexity(text: String): Float {
    val pieces = text.split(SENTENCE_BREAK).mapNotNull(::sentenceStats)
    val withoutFormulas = pieces.filterNot { it.looksLikeFormula && it.words < SHORT_SENTENCE_WORDS }
    return maxOf(score(pieces), score(withoutFormulas))
}

private fun score(sentences: List<SentenceStats>): Float {
    if (sentences.isEmpty()) return 0f
    val avgWords = sentences.sumOf { it.words }.toFloat() / sentences.size
    val avgMarkers = sentences.sumOf { it.markers }.toFloat() / sentences.size
    val lengthScore = ((avgWords - SHORT_SENTENCE_WORDS) / (LONG_SENTENCE_WORDS - SHORT_SENTENCE_WORDS))
        .coerceIn(0f, 1f)
    val clauseScore = (avgMarkers / MARKERS_FOR_MAX).coerceIn(0f, 1f)
    return LENGTH_WEIGHT * lengthScore + CLAUSE_WEIGHT * clauseScore
}

private class SentenceStats(val words: Int, val markers: Int, val looksLikeFormula: Boolean)

private fun sentenceStats(piece: String): SentenceStats? {
    val tokens = piece.split(WORD_BREAK).map { token -> token.trim(::isEdgePunctuation) }
    val words = tokens.filter(::isWord)
    if (words.isEmpty()) return null
    val clauseWords = words.count { it.lowercase() in CLAUSE_WORDS }
    val semicolon = if (piece.trimEnd().endsWith(';')) 1 else 0
    return SentenceStats(words.size, clauseWords + semicolon, looksLikeFormula(piece, tokens))
}

/**
 * 词：由撇号或连字符（-、U+2010、U+2011）连起来的若干段字母，每段非空，且至少有一段 ≥ 2 个字母
 * （X-ray、O'Brien 算词；x、x-y 这类单字母变量不算）。
 * 不用正则：重复分组在超长 token 上会递归回溯栈溢出（Codex 第 1 轮后续 3）。
 */
private fun isWord(token: String): Boolean {
    val parts = token.split('\'', '’', '-', '\u2010', '\u2011')
    val lettersOnly = parts.all { part -> part.isNotEmpty() && part.all(Char::isLetter) }
    return lettersOnly &&
        parts.any { it.length >= 2 } &&
        !CAMEL_CASE.containsMatchIn(token) &&
        token.lowercase() !in MATH_FUNCTIONS
}
