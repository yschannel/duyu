package app.ferry.reader

import app.ferry.core.model.TermUsage

/** L1 显示的文字：[text] 是换回原文之后的译文，[terms] 是换回的每一处（指向 [text] 的 UTF-16 区间，可点开术语卡）。 */
data class KeptTranslation(val text: String, val terms: List<TermSpan>) {
    override fun toString(): String = "KeptTranslation(text=${redacted(text)}, terms=${redacted(terms)})"
}

/**
 * L1：把译文里已绑定术语的约定译名换回原文（t-18-fade-ui.md 第 7 节第 1 条，本人 12/13 确认按端侧替换、不改契约）。
 *
 * - 只换 `matched = true` 的条目：没按约定译名翻的，译文里找不到确定的那几个字；译名或原文（source）为空的跳过
 *   （空原文会把译名删掉、留下零长度链接）；
 * - 长的译名先找，找到的位置占住，短的译名不能再落在里面（"二叉堆"里的"堆"不会被另一个术语拆开）；
 *   译名相同的两个术语按声明顺序先到先得；
 * - 同一个译名出现几次就换几次；
 * - 译名以拉丁字母（含 ü、é 等非 ASCII 拉丁字母）或数字开头 / 结尾时，只在词边界上换（heapsort 里的 heap、
 *   darüber 里的 über 都不动）；偏移一律按 UTF-16 计，与 TermBinding 一致；
 * - 已知局限：中文没有词边界，译名恰好是普通词的一部分时也会被换（"堆栈"里的"堆"）。要根治得让后端返回
 *   译文侧偏移，属于改契约，没做。
 */
fun keepTermsInTranslation(text: String, usages: List<TermUsage>): KeptTranslation {
    val claimed = mutableListOf<Pair<IntRange, TermUsage>>()
    val candidates = usages.filter { it.matched && it.usedTranslation.isNotEmpty() && it.source.isNotEmpty() }
        .sortedByDescending { it.usedTranslation.length }
    for (usage in candidates) {
        for (range in occurrences(text, usage.usedTranslation)) {
            if (claimed.none { (taken, _) -> taken.first <= range.last && range.first <= taken.last }) {
                claimed += range to usage
            }
        }
    }
    return rebuild(text, claimed.sortedBy { it.first.first })
}

/** [needle] 在 [text] 里不重叠的出现位置（拉丁字母、数字开头或结尾的译名要求词边界）。 */
private fun occurrences(text: String, needle: String): List<IntRange> {
    val found = mutableListOf<IntRange>()
    var from = 0
    while (true) {
        val start = text.indexOf(needle, from)
        if (start < 0) return found
        val end = start + needle.length
        if (onWordBoundary(text, start, end, needle)) {
            found += start until end
            from = end
        } else {
            from = start + 1
        }
    }
}

private fun onWordBoundary(text: String, start: Int, end: Int, needle: String): Boolean {
    val leftOk = !isLatinWordChar(needle.first()) || start == 0 || !isLatinWordChar(text[start - 1])
    val rightOk = !isLatinWordChar(needle.last()) || end == text.length || !isLatinWordChar(text[end])
    return leftOk && rightOk
}

/** 拉丁字母（按 Unicode 文字系统，含带变音符号的字母）或 ASCII 数字。中文、标点、空格都不是。 */
private fun isLatinWordChar(c: Char): Boolean =
    c in '0'..'9' || (c.isLetter() && Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN)

private fun rebuild(text: String, replacements: List<Pair<IntRange, TermUsage>>): KeptTranslation {
    val out = StringBuilder()
    val spans = mutableListOf<TermSpan>()
    var cursor = 0
    for ((range, usage) in replacements) {
        out.append(text, cursor, range.first)
        val start = out.length
        out.append(usage.source)
        spans += TermSpan(usage.termId, start, out.length)
        cursor = range.last + 1
    }
    out.append(text, cursor, text.length)
    return KeptTranslation(out.toString(), spans)
}
