package app.ferry.core.domain.fade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 句法复杂度（本人 12/13 确认）：0.6 × 句长分 + 0.4 × 从句分。
 * 句长分 = clamp((每句平均词数 − 10) / 20, 0, 1)；从句分 = clamp(每句平均从句标记数 / 3, 0, 1)。
 * 公式、变量名（含数字或符号、单个字母、驼峰）、数学函数名不算词。
 */
class SyntaxComplexityTest {
    private data class Case(val name: String, val text: String, val expected: Float)

    private val thirtyWords = "The algorithm visits every node in the graph exactly once and records the distance " +
        "from the source vertex to each node it reaches during the breadth first search procedure today."

    private val cases = listOf(
        Case("空串", "", 0f),
        Case("只有空白", "  \n\t ", 0f),
        Case("短句：单个字母的冠词不计，3 词", "A heap is a tree.", 0f),
        Case("长句：30 词、无从句", thirtyWords, 0.6f),
        Case("长句超过 30 词时句长分封顶", "$thirtyWords $thirtyWords".replace("today. The", "today and the"), 0.6f),
        Case(
            "多从句：14 词、when / because / which",
            "We stop when the queue is empty, because every vertex which remains is unreachable.",
            0.6f * 0.2f + 0.4f
        ),
        Case(
            "从句分封顶：21 词、5 个标记（大小写不敏感）",
            "If the key is smaller, which happens when the parent that we compare is larger, " +
                "we swap because the order breaks.",
            0.6f * 0.55f + 0.4f
        ),
        Case(
            "分号断句并计一个从句标记：3 句 10 词",
            "We push the node. We pop it; then we stop.",
            0.4f * (1f / 9f)
        ),
        Case("只有公式", "x_i = a_{i-1} + 2n; f(x) = O(n log n).", 0f),
        Case("只有公式（无标点）", "T(n) = 2T(n/2) + Θ(n)", 0f),
        Case(
            "代码里没有空白跟随的分号不断句、不计标记",
            "We loop for(i=0;i<n;i++) over every element of the array once.",
            0f
        ),
        Case(
            "缩写里的句点会断句（已知的启发式误差）",
            "See e.g. the heap, which grows.",
            0.4f * (1f / 2f / 3f)
        )
    )

    @Test
    fun `表驱动：短句、长句、多从句、空串、只有公式`() {
        cases.forEach { assertEquals(it.name, it.expected, syntaxComplexity(it.text), 1e-4f) }
    }

    @Test
    fun `公式和变量名不参与计数`() {
        val withFormula = "The cost T(n) = O(n log n) of each step x_i is bounded by the height h_max " +
            "of heapSize + 1 nodes."
        val plain = "The cost of each step is bounded by the height of nodes."
        assertEquals(syntaxComplexity(plain), syntaxComplexity(withFormula), 0f)
        // 12 词：句长分 (12 − 10) / 20；若公式 token 也计数，两者不会相等
        assertEquals(0.6f * (2f / 20f), syntaxComplexity(plain), 1e-4f)
    }

    @Test
    fun `结果总在 0 到 1 之间`() {
        val extreme = List(200) { "which" }.joinToString(" ")
        (cases.map { it.text } + extreme).forEach {
            val value = syntaxComplexity(it)
            assertTrue("$value", value in 0f..1f)
        }
        assertEquals(1f, syntaxComplexity(extreme), 1e-4f)
    }

    /** Codex 第 1 轮 P1-1：只剥外围标点，数学符号（\、^、$ 等）留在 token 里，公式片段不能被算成一句来稀释分数。 */
    @Test
    fun `纯公式片段放在段首或段尾都不改变分数（各种记法）`() {
        val fragments = listOf(
            "\\pi = 3.14.",
            "\\alpha + \\beta = \\gamma.",
            "\$x^2 + y^2 = r^2\$.",
            "π r² ≈ 3.14.",
            "(a + b) / 2 = c.",
            "f: X → Y.",
            "[\\frac{n}{2}].",
            "\\log n; \\max(a, b).",
            "x' = 42!",
            "T(n) = 2T(n/2) + Θ(n)?"
        )
        val base = syntaxComplexity(thirtyWords)
        fragments.forEach {
            assertEquals("段尾 $it", base, syntaxComplexity("$thirtyWords $it"), 0f)
            assertEquals("段首 $it", base, syntaxComplexity("$it $thirtyWords"), 0f)
        }
    }

    /**
     * Codex 第 3 轮 P1：多字母变量（AB、Δx、FF）本身就是字母，按 token 判不出来；
     * 公式片段不管写成什么样，都不能单独成句稀释分数。长句和近阈值句都查。
     */
    @Test
    fun `含多字母变量的公式片段放在段首或段尾都不改变分数`() {
        val fragments = listOf(
            "Δx′ = 0.",
            "AB′ = 2.",
            "AB″ = 2.",
            "0–FF.",
            "AB + BC = AD.",
            "AB + BC + CD = AD.",
            "Δx = x′ − x.",
            "Δx′.", // 只有撇号这一个数学记号
            "AB″ CD‴.",
            "\\alpha AB.", // 只有 MATH_MARKS（\）这一个数学记号
            "AB^T CD.", // 只有 ^ 这一个数学记号
            "\\sum_{i} AB_i ≤ CD.",
            "Let AB = 2.", // let 不在虚词表：定义式按公式处理，丢掉短句只会多给翻译
            "See Figure 3.", // 含数字、无虚词的短句被当成公式：同样只会多给翻译
            // Codex 第 4 轮 P1-2：单字母变量 a、i、A 不算虚词，运算符两侧有没有空白都一样
            "AB = a + b.",
            "AB = a+b.",
            "AB = i + b.",
            "AB = A + B.",
            "AB = (a + b).",
            "AB = x + b."
        )
        listOf(thirtyWords, nearThreshold).forEach { base ->
            val expected = syntaxComplexity(base)
            fragments.forEach {
                assertEquals("段尾 $it", expected, syntaxComplexity("$base $it"), 0f)
                assertEquals("段首 $it", expected, syntaxComplexity("$it $base"), 0f)
            }
        }
    }

    /** Codex 第 4 轮复现句：27 词、无虚词，0.51。 */
    private val noFunctionWords = "Modern processors improve overall performance through speculative execution, " +
        "dynamic branch prediction, register renaming, instruction scheduling, memory disambiguation, " +
        "aggressive hardware prefetching, sophisticated cache replacement policies, plus simultaneous multithreading."

    /**
     * Codex 第 4 轮 P1-1：没有虚词、带引用编号的长句是正文，不能整句丢掉。
     * 公式识别只能让分数上升或不变，不能比"全部当正文"更低。
     */
    @Test
    fun `带引用编号或数字的无虚词长句照常计数`() {
        val base = syntaxComplexity(noFunctionWords)
        assertEquals(0.6f * (17f / 20f), base, 1e-4f)
        val cited = noFunctionWords.replace("multithreading.", "multithreading [3].")
        assertEquals("引用编号", base, syntaxComplexity(cited), 0f)
        assertEquals("数字", base, syntaxComplexity(noFunctionWords.replace("plus", "plus 2")), 0f)
        // 长句与公式片段混在一起：长句保留、片段丢掉
        assertEquals("长句 + 公式片段", base, syntaxComplexity("$cited Δx′ = 0."), 0f)
        // 分号连接的两句：分号前带不带 [3] 分数一样
        val second = nearThreshold.replace("minimum spanning ", "")
        val plain = noFunctionWords.removeSuffix(".") + "; " + second
        val withCitation = noFunctionWords.removeSuffix(".") + " [3]; " + second
        assertEquals("分号", syntaxComplexity(plain), syntaxComplexity(withCitation), 0f)
        assertTrue(syntaxComplexity(plain) >= COMPLEX_SYNTAX_THRESHOLD)
    }

    /**
     * 丢掉疑似公式的短句时，句长分不会下降，但从句分可能下降（它带的句末分号是全段唯一的从句标记）。
     * 这时取"全部当正文"的分数：公式识别只能让分数上升或不变。
     */
    @Test
    fun `丢掉公式片段会让分数下降时按全部当正文计`() {
        val text = "Let AB = CD; we push the node."
        // 两句：3 词带 1 个分号标记、5 词无标记 → 从句分 (1 / 2) / 3，句长分 0
        assertEquals(0.4f * (1f / 2f / 3f), syntaxComplexity(text), 1e-4f)
    }

    /** 对照：只要有英文虚词就仍算一句（含数学记号也算）；没有数学记号的短句不受虚词规则影响。 */
    @Test
    fun `含虚词或不含数学记号的短句照常算一句`() {
        val twoWordSentence = 0.6f * ((32f / 2f - 10f) / 20f) // 30 词 + 2 词，平均 16 词
        listOf("It costs 2.", "AB is 2.", "Proof follows.", "Insertion sorts.").forEach {
            assertEquals(it, twoWordSentence, syntaxComplexity("$thirtyWords $it"), 1e-4f)
        }
        // 已知局限：含虚词的公式片段仍算一句（写在 PR 里）
        assertEquals(twoWordSentence, syntaxComplexity("$thirtyWords AB is n = 2."), 1e-4f)
    }

    /** Codex 第 1 轮 P1-2：分词和断句对所有 Unicode 空白一视同仁。 */
    @Test
    fun `Unicode 空白与普通空格等价`() {
        val texts = listOf(thirtyWords, "We push the node. We pop it; then we stop.")
        val separators = listOf('\u00A0', '\u202F', '\u2007', '\u2009', '\u3000', '\u2028', '\t', '\n')
        texts.forEach { text ->
            separators.forEach { sep ->
                val replaced = text.replace(' ', sep)
                assertEquals("U+%04X".format(sep.code), syntaxComplexity(text), syntaxComplexity(replaced), 0f)
            }
        }
    }

    /** 10 个基础词 + 待测 token：算词时 11 词（0.03），不算时 10 词（0）。 */
    @Test
    fun `复合词与撇号的口径`() {
        val cases = listOf(
            "X-ray" to true, // 有一段 ≥ 2 个字母就算词
            "O'Brien" to true,
            "O’Brien" to true,
            "don't" to true,
            "naïve" to true,
            "Straße" to true,
            "'heap'" to true, // 外围引号剥掉
            "x-y" to false, // 每段都是单个字母：变量表达式
            "x'" to false, // 撇号（导数记号）剥掉后剩单个字母
            "e.g" to false,
            "n-1" to false,
            "heapSize" to false
        )
        val baseWords = List(10) { "heap" }.joinToString(" ")
        cases.forEach { (token, isWord) ->
            val expected = if (isWord) 0.6f * (1f / 20f) else 0f
            assertEquals(token, expected, syntaxComplexity("$baseWords $token"), 1e-4f)
        }
    }

    /** Codex 第 2 轮复现句：27 词，0.51，紧挨"复杂"阈值上方；少算一个词就掉到阈值下。 */
    private val nearThreshold = "The algorithm visits every node in the graph exactly once and records " +
        "the distance from the source vertex to each node in the resulting minimum spanning tree."

    /**
     * Codex 第 2 轮 P1：正文排版标点（破折号、省略号、各国引号、括号、脚注符号）包在任何一个词外面，都不能让这个词消失。
     * 逐个位置、逐种包法检查，与原句分数完全相等。
     */
    @Test
    fun `正文排版标点包住任意一个词都不改变分数`() {
        val wrappers = listOf(
            "" to "—", "" to "–", "" to "―", "" to "…", "—" to "", "…" to "",
            "「" to "」", "『" to "』", "“" to "”", "‘" to "’", "„" to "“", "«" to "»", "‹" to "›",
            "\"" to "\"", "'" to "'", "(" to ")", "[" to "]", "{" to "}", "（" to "）", "【" to "】",
            "" to "†", "" to "‡", "" to "§", "" to "¶", "•" to "",
            "" to ":", "" to ",", "" to "，", "¿" to "", "¡" to "",
            "" to "-", "" to "\u2010" // 悬挂连字符：pre- and post-order
        )
        // 不放句末标点（. ! ? ;）：它们后跟空白本来就断句，会改变句数
        val base = syntaxComplexity(nearThreshold)
        assertTrue(base >= COMPLEX_SYNTAX_THRESHOLD)
        val words = nearThreshold.removeSuffix(".").split(" ")
        wrappers.forEach { (open, close) ->
            words.indices.forEach { i ->
                val text = words.mapIndexed { j, w -> if (j == i) "$open$w$close" else w }.joinToString(" ") + "."
                assertEquals(text, base, syntaxComplexity(text), 0f)
            }
        }
    }

    /** 不带空格的破折号、省略号连着两个词（tree—the、node…and）时，与中间是空格等价。 */
    @Test
    fun `破折号和省略号连接的两个词分别计数`() {
        val base = syntaxComplexity(nearThreshold)
        listOf("—", "–", "―", "\u2012", "…").forEach { sep ->
            assertEquals(sep, base, syntaxComplexity(nearThreshold.replace("graph exactly", "graph${sep}exactly")), 0f)
        }
        // 连字符（含 U+2010、U+2011）仍是复合词内部的连接符：minimum-spanning 算一个词，27 → 26 词
        listOf("-", "\u2010", "\u2011").forEach { joiner ->
            val joined = nearThreshold.replace("minimum spanning", "minimum${joiner}spanning")
            assertEquals("U+%04X".format(joiner[0].code), 0.6f * (16f / 20f), syntaxComplexity(joined), 1e-4f)
        }
    }

    /** Codex 第 1 轮后续 3：超长 token 不能让正则递归回溯栈溢出。 */
    @Test
    fun `超长 token 不崩溃`() {
        listOf("aa-b".repeat(5000), "aa'".repeat(5000), "a".repeat(100_000), "x_".repeat(50_000)).forEach {
            assertTrue(syntaxComplexity(it) in 0f..1f)
        }
    }
}
