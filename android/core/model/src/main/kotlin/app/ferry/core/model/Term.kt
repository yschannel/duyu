package app.ferry.core.model

/** 术语：业务唯一键 (courseId, lemmaKey(lemma))。 */
data class Term(
    val id: String,
    val courseId: String,
    val lemma: String,
    val surfaceForms: List<String>,
    val senses: List<Sense>,
    val chosenSenseId: String
)

/** 义项：业务唯一键 (termId, subjectTag, translation)。 */
data class Sense(
    val id: String,
    val subjectTag: String,
    val translation: String,
    val gloss: String,
    val authority: Authority
)

/** 优先级从高到低。 */
enum class Authority { PERSONAL, COURSE, STANDARD, MODEL }

/** 绑定的身份 = (segmentId, start, end)；偏移是 UTF-16 码元、左闭右开。 */
data class TermBinding(
    val segmentId: String,
    val termId: String,
    val senseId: String,
    val start: Int,
    val end: Int,
    val confidence: Float
)

/**
 * Term 的身份键（data-model.md 第 1 节、ADR-0003 D11）：转小写（Locale.ROOT），
 * 按 [Char.isWhitespace] 判断空白（含 U+00A0），连续空白合并为一个 U+0020，去首尾空白。
 * 改这个函数等于改 Term 的身份，需要迁移和新的 ADR。
 */
fun lemmaKey(lemma: String): String {
    val out = StringBuilder(lemma.length)
    var pendingSpace = false
    // String.lowercase() 固定使用 Locale.ROOT，不受设备语言影响
    for (ch in lemma.lowercase()) {
        if (ch.isWhitespace()) {
            pendingSpace = out.isNotEmpty()
        } else {
            if (pendingSpace) out.append(' ')
            pendingSpace = false
            out.append(ch)
        }
    }
    return out.toString()
}
