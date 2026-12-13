package app.ferry.term

import app.ferry.core.database.dao.TermDao
import javax.inject.Inject

/** 只用已有的 TermDao.getTerm（T-16b 不新增查询）：术语和它当前采用的义项。 */
class DaoTermCardSource @Inject constructor(private val terms: TermDao) : TermCardSource {
    override suspend fun term(termId: String): TermSense? {
        val term = terms.getTerm(termId) ?: return null
        // chosenSenseId 有外键指向 sense（data-model.md 第 6 节），正常一定找得到
        return term.senses.firstOrNull { it.id == term.chosenSenseId }
            ?.let { TermSense(term.id, term.lemma, it.translation, it.gloss, it.authority) }
    }
}
