package app.ferry.reader

import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.dao.MasteryDao
import app.ferry.core.database.dao.SegmentDao
import app.ferry.core.database.dao.TermBindingDao
import app.ferry.core.database.dao.TranslationDao
import app.ferry.core.database.entity.SegmentEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.domain.fade.countUnmasteredTerms
import app.ferry.core.domain.translation.bindingFingerprint
import app.ferry.core.model.Segment
import app.ferry.core.model.TermState
import javax.inject.Inject

/** 阅读页的数据来源；UI 层不直接碰 Room（android/AGENTS.md）。 */
interface ReaderSource {
    /** 文档标题；文档不存在时返回 null。 */
    suspend fun title(docId: String): String?

    /** 文档的全部段落，按 readingOrder；文档不存在时返回空列表。 */
    suspend fun load(docId: String): List<ReaderParagraph>
}

/**
 * 只用已有的 DAO 查询（T-11 不新增查询）：每个已抽取的段落读一次绑定、按当前指纹查一次译文；
 * 渐隐要的未掌握术语数按 termId 逐个查 MasteryDao（一次 load 里每个术语只查一次）。
 * 一章约三百段，打开时在 Room 的查询线程上一次读完。
 */
class DaoReaderSource @Inject constructor(
    private val documents: DocumentDao,
    private val segments: SegmentDao,
    private val bindings: TermBindingDao,
    private val translations: TranslationDao,
    private val mastery: MasteryDao
) : ReaderSource {
    override suspend fun title(docId: String): String? = documents.get(docId)?.title

    override suspend fun load(docId: String): List<ReaderParagraph> {
        val states = mutableMapOf<String, TermState?>()
        return segments.getByDocument(docId).map(SegmentEntity::toModel).map { paragraphOf(it, states) }
    }

    /**
     * t-18-fade-ui.md 第 7 节第 6 条：段内绑定按 termId 去重后逐个查 Mastery；没有记录时为 null，
     * 由 countUnmasteredTerms 按 UNSEEN 计。[states] 是本次 load 内的缓存。
     */
    private suspend fun unmastered(termIds: Collection<String>, states: MutableMap<String, TermState?>): Int =
        countUnmasteredTerms(
            termIds.toSet().map { id ->
                if (id !in states) states[id] = mastery.get(id)?.toModel()?.state
                states[id]
            }
        )

    /** data-model.md 第 3 节：只有一条规则——存在 bindingFingerprint 等于段落当前指纹的译文，才可用。 */
    private suspend fun paragraphOf(segment: Segment, states: MutableMap<String, TermState?>): ReaderParagraph {
        // 未抽取时绑定集合为空只是"还没准备好"，不能按空指纹找译文
        if (segment.termsExtractedAt == null) {
            return ReaderParagraph(
                segment.id,
                segment.text,
                segment.role,
                ParagraphTranslation.Analyzing,
                page = segment.page
            )
        }
        val bound = bindings.getBySegment(segment.id).map { it.toModel() }
        val fingerprint = bindingFingerprint(bound)
        val translation = translations.get(segment.id, fingerprint)?.toModel()?.toReady()
            ?: ParagraphTranslation.Pending
        val terms = bound.map { TermSpan(it.termId, it.start, it.end) }
        return ReaderParagraph(
            segment.id,
            segment.text,
            segment.role,
            translation,
            fingerprint,
            segment.page,
            terms,
            unmasteredTerms = unmastered(bound.map { it.termId }, states)
        )
    }
}
