package app.ferry.reader

import app.ferry.core.model.TermUsage
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * L1：译文里已绑定术语的约定译名换回原文（t-18-fade-ui.md 第 7 节第 1 条：只对 matched = true 的条目，
 * 译文侧没有偏移，按文字找）。表驱动：每条给出译文、术语使用声明、期望的显示文字和可点区间。
 */
class KeptTranslationTest {
    private data class Case(
        val name: String,
        val text: String,
        val usages: List<TermUsage>,
        val shown: String,
        val spans: List<TermSpan>
    )

    private fun usage(id: String, source: String, used: String, matched: Boolean = true) =
        TermUsage(id, source, used, matched)

    private val cases = listOf(
        Case(
            "单个术语换回原文，区间指向显示文字里的原文",
            "二叉堆是一棵完全二叉树。",
            listOf(usage("t1", "binary heap", "二叉堆")),
            "binary heap是一棵完全二叉树。",
            listOf(TermSpan("t1", 0, 11))
        ),
        Case(
            "matched = false 不替换",
            "二叉堆是一棵完全二叉树。",
            listOf(usage("t1", "binary heap", "二叉堆", matched = false)),
            "二叉堆是一棵完全二叉树。",
            emptyList()
        ),
        Case(
            "同一译名出现多次：每一处都换，各自可点",
            "堆排序先建堆，再从堆顶取数。",
            listOf(usage("t1", "heap", "堆")),
            "heap排序先建heap，再从heap顶取数。",
            listOf(TermSpan("t1", 0, 4), TermSpan("t1", 8, 12), TermSpan("t1", 15, 19))
        ),
        Case(
            "译名是另一个术语译名的一部分：长的先换，短的不再拆它",
            "二叉堆不是一般的堆。",
            listOf(usage("t1", "heap", "堆"), usage("t2", "binary heap", "二叉堆")),
            "binary heap不是一般的heap。",
            listOf(TermSpan("t2", 0, 11), TermSpan("t1", 16, 20))
        ),
        Case(
            "已知局限：译名是普通词的一部分（堆栈）也会被换掉——译文侧没有偏移，中文没有词边界",
            "堆栈和堆不同。",
            listOf(usage("t1", "heap", "堆")),
            "heap栈和heap不同。",
            listOf(TermSpan("t1", 0, 4), TermSpan("t1", 6, 10))
        ),
        Case(
            "拉丁字母译名只在词边界上换：heapsort 里的 heap 不动",
            "heap 与 heapsort",
            listOf(usage("t1", "Haufen", "heap")),
            "Haufen 与 heapsort",
            listOf(TermSpan("t1", 0, 6))
        ),
        Case(
            "两个术语用了同一个译名：按声明顺序，先到的占位",
            "键",
            listOf(usage("t1", "key", "键"), usage("t2", "keyword", "键")),
            "key",
            listOf(TermSpan("t1", 0, 3))
        ),
        Case(
            "空译名跳过，不在每个位置插入原文",
            "二叉堆",
            listOf(usage("t1", "heap", ""), usage("t2", "binary heap", "二叉堆")),
            "binary heap",
            listOf(TermSpan("t2", 0, 11))
        ),
        Case(
            "译文里没有这个译名（模型改了说法）：不换、不报错",
            "这是一棵树。",
            listOf(usage("t1", "heap", "堆")),
            "这是一棵树。",
            emptyList()
        ),
        Case(
            "多个术语混排：后面的区间按前面替换后的长度平移",
            "在二叉堆里，键最大的在根。",
            listOf(usage("t1", "binary heap", "二叉堆"), usage("t2", "key", "键"), usage("t3", "root", "根")),
            "在binary heap里，key最大的在root。",
            listOf(TermSpan("t1", 1, 12), TermSpan("t2", 14, 17), TermSpan("t3", 21, 25))
        ),
        Case(
            "source 为空的条目跳过：不删掉译名、不生成零长度链接",
            "二叉堆的键",
            listOf(usage("t1", "", "二叉堆"), usage("t2", "key", "键")),
            "二叉堆的key",
            listOf(TermSpan("t2", 4, 7))
        ),
        Case(
            "前面有代理对（数学斜体 x 占两个 UTF-16 单元）：区间按 UTF-16 计",
            "𝑥 是二叉堆",
            listOf(usage("t1", "binary heap", "二叉堆")),
            "𝑥 是binary heap",
            listOf(TermSpan("t1", 4, 15))
        ),
        Case(
            "代理对夹在多个术语之间：每个区间都按替换后的 UTF-16 长度平移",
            "键𝑥根𝑥二叉堆",
            listOf(usage("t1", "key", "键"), usage("t2", "root", "根"), usage("t3", "binary heap", "二叉堆")),
            "key𝑥root𝑥binary heap",
            listOf(TermSpan("t1", 0, 3), TermSpan("t2", 5, 9), TermSpan("t3", 11, 22))
        ),
        Case(
            "非 ASCII 拉丁字母也算词的一部分：darüber 里的 über、heapé 里的 heap 不动",
            "über darüber heap heapé",
            listOf(usage("t1", "over", "über"), usage("t2", "Haufen", "heap")),
            "over darüber Haufen heapé",
            listOf(TermSpan("t1", 0, 4), TermSpan("t2", 13, 19))
        )
    )

    @Test
    fun `L1 只把 matched 的约定译名换回原文`() {
        for (case in cases) {
            val kept = keepTermsInTranslation(case.text, case.usages)
            assertEquals(case.name, case.shown, kept.text)
            assertEquals(case.name, case.spans, kept.terms)
            for (span in kept.terms) {
                val source = case.usages.first { it.termId == span.termId }.source
                assertEquals(case.name, source, kept.text.substring(span.start, span.end))
            }
        }
    }
}
