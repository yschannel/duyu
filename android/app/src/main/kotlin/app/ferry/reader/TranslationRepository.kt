package app.ferry.reader

import android.database.sqlite.SQLiteConstraintException
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.entity.TranslationEntity
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.domain.translation.bindingFingerprint
import app.ferry.core.model.Segment
import app.ferry.core.model.Sense
import app.ferry.core.model.TermBinding
import app.ferry.core.network.ApiFailure
import app.ferry.core.network.model.SegmentResultDto
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.model.TranslateSegmentDto
import app.ferry.core.network.stream.TranslateEvent
import app.ferry.importer.toContextDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/** 一段的翻译结果，按到达顺序给出；请求里每一段（已抽取的）恰好一个。 */
sealed interface SegmentOutcome {
    val segmentId: String

    data class Translated(
        override val segmentId: String,
        val fingerprint: String,
        val translation: ParagraphTranslation.Ready
    ) : SegmentOutcome

    /** 服务端拒绝翻译这一段：显示"无法翻译该段"。 */
    data class Blocked(override val segmentId: String) : SegmentOutcome

    /** 没拿到可用的结果（离线、中断、不合契约）：显示"暂时无法翻译"，可以重试。 */
    data class Unavailable(override val segmentId: String) : SegmentOutcome
}

/** 阅读页翻译一组段落；生产实现是 [TranslationRepository]。 */
fun interface DocumentTranslation {
    fun translate(docId: String, segmentIds: List<String>): Flow<SegmentOutcome>
}

/** `/v1/translate`；生产实现是 FerryApiClient::translate。 */
fun interface TranslateApi {
    fun translate(request: TranslateRequest): Flow<TranslateEvent>
}

/**
 * 译文的请求与缓存（data-model.md 第 3 节、backend-api.md 第 3 节）：
 *
 * - 只翻译已抽取术语的段落（未抽取的绑定集合为空只是"还没准备好"）；
 * - 指纹在发请求时按那一刻的绑定计算，结果写在这个指纹下（缓存键 = (segmentId, bindingFingerprint)）；
 * - 已经有当前指纹下的译文就直接给出，不再请求；
 * - 同一段被两次请求先后写入时，保留先写的那份（不报错）；
 * - 有认不出的疑点 kind 的结果只给界面、不写库；不合契约的结果既不给界面也不写库。
 *
 * 不记录任何日志：请求和结果里都是用户原文和译文（AGENTS.md 第 5 节隐私）。
 */
class TranslationRepository(
    private val db: FerryDatabase,
    private val api: TranslateApi,
    private val now: () -> Long,
    private val targetLang: String = TARGET_LANG
) : DocumentTranslation {
    private class Prepared(val segment: Segment, val fingerprint: String)

    override fun translate(docId: String, segmentIds: List<String>): Flow<SegmentOutcome> = flow {
        val document = db.documentDao().get(docId) ?: return@flow
        val wanted = segmentIds.toSet()
        val segments = db.segmentDao().getByDocument(docId).map { it.toModel() }
            .filter { it.id in wanted && it.termsExtractedAt != null }
        val course = db.courseSpaceDao().get(document.courseId)?.toModel()
        if (course == null) {
            segments.forEach { emit(SegmentOutcome.Unavailable(it.id)) }
            return@flow
        }
        val toRequest = mutableListOf<Pair<Prepared, TranslateSegmentDto>>()
        for (segment in segments) {
            val bindings = db.termBindingDao().getBySegment(segment.id).map { it.toModel() }
            val fingerprint = bindingFingerprint(bindings)
            val cached = db.translationDao().get(segment.id, fingerprint)?.toModel()
            val dto = if (cached == null) {
                val senses = sensesOf(bindings)
                segment.toTranslateDto(bindings) { senses[it.senseId] }
            } else {
                null
            }
            when {
                cached != null -> emit(SegmentOutcome.Translated(segment.id, fingerprint, cached.toReady()))
                dto == null -> emit(SegmentOutcome.Unavailable(segment.id))
                else -> toRequest += Prepared(segment, fingerprint) to dto
            }
        }
        if (toRequest.isEmpty()) return@flow
        val request = TranslateRequest(course.toContextDto(), targetLang, toRequest.map { it.second })
        collectResults(request, toRequest.map { it.first }.associateBy { it.segment.id })
    }

    /** 逐个事件转成结果；流结束时没有结果的段落一律 Unavailable，不静默丢段。 */
    private suspend fun FlowCollector<SegmentOutcome>.collectResults(
        request: TranslateRequest,
        prepared: Map<String, Prepared>
    ) {
        val settled = mutableSetOf<String>()
        suspend fun settle(outcome: SegmentOutcome) {
            if (outcome.segmentId in prepared && settled.add(outcome.segmentId)) emit(outcome)
        }
        api.translate(request).collect { event ->
            when (event) {
                is TranslateEvent.Segment -> prepared[event.result.segmentId]
                    ?.takeUnless { event.result.segmentId in settled }
                    ?.let { settle(store(it, event.result)) }
                is TranslateEvent.SegmentError -> settle(segmentError(event))
                is TranslateEvent.Malformed -> event.segmentId?.let { settle(SegmentOutcome.Unavailable(it)) }
                is TranslateEvent.Failed -> prepared.keys.forEach { settle(wholeBatch(it, event.failure)) }
                else -> Unit
            }
        }
        prepared.keys.forEach { settle(SegmentOutcome.Unavailable(it)) }
    }

    private fun segmentError(event: TranslateEvent.SegmentError): SegmentOutcome =
        if (event.code == CONTENT_BLOCKED) {
            SegmentOutcome.Blocked(event.segmentId)
        } else {
            SegmentOutcome.Unavailable(event.segmentId)
        }

    private fun wholeBatch(segmentId: String, failure: ApiFailure): SegmentOutcome =
        if (failure == ApiFailure.ContentBlocked) {
            SegmentOutcome.Blocked(segmentId)
        } else {
            SegmentOutcome.Unavailable(segmentId)
        }

    private suspend fun store(prepared: Prepared, result: SegmentResultDto): SegmentOutcome {
        val id = prepared.segment.id
        val fingerprint = prepared.fingerprint
        return when (val mapped = result.toMapped(fingerprint, prepared.segment.text.length, now())) {
            MappedResult.Invalid -> SegmentOutcome.Unavailable(id)
            is MappedResult.DisplayOnly -> SegmentOutcome.Translated(id, fingerprint, mapped.ready)
            is MappedResult.Cacheable -> {
                val kept = insertOrKeepExisting(mapped.translation.toEntity())
                SegmentOutcome.Translated(id, fingerprint, kept.toModel().toReady())
            }
        }
    }

    /** 先写先得：同一 (segmentId, fingerprint) 已经有一份时保留它，给出库里那份。 */
    private suspend fun insertOrKeepExisting(entity: TranslationEntity): TranslationEntity {
        val dao = db.translationDao()
        dao.get(entity.segmentId, entity.bindingFingerprint)?.let { return it }
        return try {
            dao.insert(entity)
            entity
        } catch (@Suppress("SwallowedException") e: SQLiteConstraintException) {
            // 查和写之间被另一次请求抢先写入：主键冲突，以库里那份为准
            dao.get(entity.segmentId, entity.bindingFingerprint) ?: entity
        }
    }

    /** 绑定用到的义项，按 senseId 索引；绑定指向的义项找不到时，`toTranslateDto` 不发这一段。 */
    private suspend fun sensesOf(bindings: List<TermBinding>): Map<String, Sense> {
        val wanted = bindings.associateBy { it.senseId }
        return bindings.map { it.termId }.distinct()
            .flatMap { db.termDao().getTerm(it)?.senses.orEmpty() }
            .filter { it.id in wanted }
            .associateBy { it.id }
    }

    companion object {
        const val TARGET_LANG = "zh-CN"
        private const val CONTENT_BLOCKED = "CONTENT_BLOCKED"
    }
}
