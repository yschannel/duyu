package app.ferry.core.domain.fade

/** 平均句长不超过这么多词时，句长分为 0。 */
private const val SHORT_SENTENCE_WORDS = 10f

/** 平均句长达到这么多词时，句长分为 1。 */
private const val LONG_SENTENCE_WORDS = 30f

/** 每句平均从句标记达到这个数时，从句分为 1。 */
private const val MARKERS_FOR_MAX = 3f

private const val LENGTH_WEIGHT = 0.6f
private const val CLAUSE_WEIGHT = 0.4f

/** 句末标点（含分号）后跟空白就断句；代码里 `i<n;i++` 这类不跟空白的分号不断。 */
private val SENTENCE_BREAK = Regex("(?<=[.!?;])\\s+")
private val WHITESPACE = Regex("\\s+")

/** 词：至少两个字母，中间可带撇号或连字符。单个字母（变量、冠词 a）不算。 */
private val WORD = Regex("\\p{L}{2,}(?:['’-]\\p{L}+)*")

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
 * 句法复杂度启发式（data-model.md 第 4 节"句长 + 从句标记"，公式与阈值本人 12/13 确认），返回 0..1：
 * 0.6 × clamp((每句平均词数 − 10) / 20) + 0.4 × clamp(每句平均从句标记数 / 3)。
 * 从句标记是 [CLAUSE_WORDS] 里的词（不分大小写），以及句末的分号。
 * 公式和变量名不计数：含数字或符号的 token、单个字母、驼峰写法、常见数学函数名都不算词；
 * 没有词的片段不算一句，所以只有公式的段落得 0。
 */
fun syntaxComplexity(text: String): Float {
    val sentences = text.split(SENTENCE_BREAK).mapNotNull(::sentenceStats)
    if (sentences.isEmpty()) return 0f
    val avgWords = sentences.sumOf { it.words }.toFloat() / sentences.size
    val avgMarkers = sentences.sumOf { it.markers }.toFloat() / sentences.size
    val lengthScore = ((avgWords - SHORT_SENTENCE_WORDS) / (LONG_SENTENCE_WORDS - SHORT_SENTENCE_WORDS))
        .coerceIn(0f, 1f)
    val clauseScore = (avgMarkers / MARKERS_FOR_MAX).coerceIn(0f, 1f)
    return LENGTH_WEIGHT * lengthScore + CLAUSE_WEIGHT * clauseScore
}

private class SentenceStats(val words: Int, val markers: Int)

private fun sentenceStats(piece: String): SentenceStats? {
    val words = piece.split(WHITESPACE)
        .map { token -> token.trim { !it.isLetterOrDigit() } }
        .filter(::isWord)
    if (words.isEmpty()) return null
    val clauseWords = words.count { it.lowercase() in CLAUSE_WORDS }
    val semicolon = if (piece.trimEnd().endsWith(';')) 1 else 0
    return SentenceStats(words.size, clauseWords + semicolon)
}

private fun isWord(token: String): Boolean =
    WORD.matches(token) && !CAMEL_CASE.containsMatchIn(token) && token.lowercase() !in MATH_FUNCTIONS
