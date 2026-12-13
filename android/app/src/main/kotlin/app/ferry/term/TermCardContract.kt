package app.ferry.term

import app.ferry.core.model.Authority
import app.ferry.reader.redacted

/**
 * 术语卡（F7 必做）：原词、本课释义与译名、来源层级、阅读出处。
 * 本课释义与译名 = 术语当前采用的义项（Term.chosenSenseId，data-model.md 第 2 节）。
 */
data class TermSense(
    val termId: String,
    val lemma: String,
    val translation: String,
    val gloss: String,
    val authority: Authority
) {
    override fun toString(): String = "TermSense(termId=$termId, lemma=${redacted(lemma)}, " +
        "translation=${redacted(translation)}, gloss=${redacted(gloss)}, authority=$authority)"
}

/** 阅读出处：段落 [segmentId] 在第 [page] 页，[sentence] 是术语所在的原句。 */
data class TermSourceRef(val segmentId: String, val page: Int, val sentence: String) {
    override fun toString(): String = "TermSourceRef(segmentId=$segmentId, page=$page, sentence=${redacted(sentence)})"
}

/** [source] 为 null：这份文档里没有这个术语的绑定（不该发生，界面只给已绑定的术语加点击）。 */
data class TermCard(val sense: TermSense, val docTitle: String, val source: TermSourceRef?) {
    override fun toString(): String = "TermCard(sense=$sense, docTitle=${redacted(docTitle)}, source=$source)"
}

sealed interface TermCardState {
    data object Loading : TermCardState

    /** 术语在库里找不到（如数据被清掉）。 */
    data object Missing : TermCardState

    data class Ready(val card: TermCard) : TermCardState
}

/** 术语卡的数据来源；UI 层不直接碰 Room（android/AGENTS.md）。生产实现是 [DaoTermCardSource]。 */
fun interface TermCardSource {
    /** 术语和它当前采用的义项；术语不存在时返回 null。 */
    suspend fun term(termId: String): TermSense?
}

/** 测试与 UI 自动化用的节点标签。 */
object TermCardTags {
    const val CARD = "term_card"
    const val SOURCE = "term_card_source"
    const val CLOSE = "term_card_close"
}
