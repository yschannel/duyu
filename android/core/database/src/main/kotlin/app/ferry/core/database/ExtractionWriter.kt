package app.ferry.core.database

import app.ferry.core.database.entity.SenseEntity
import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.database.entity.TermEntity
import app.ferry.core.database.mapping.JsonColumns
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.Correction
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.Segment
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.model.lemmaKey
import java.util.UUID

/** 本批里实际写入的段落，和因为已经抽取过而整段丢弃的段落，都按 batch.segmentIds 的顺序。 */
data class ExtractionResult(val written: List<String>, val skipped: List<String>)

/**
 * 提交一批术语抽取结果的事务写入类（data-model.md 第 6 节"导入的提交单元"第 2–4 步，第 1 节合并规则，
 * 第 5 节第 8 步迟到绑定；ADR-0003 D9、D10）。事务经 [writeTransaction]。
 *
 * 幂等靠"已抽取就跳过"：事务里重新读段落，只处理 termsExtractedAt == null 的；其余段落上的结果整段丢弃，
 * 只落在这些段落上的术语也整条忽略（不建 Term、不并 surfaceForms）。整批都已抽取时什么都不改。
 */
class ExtractionWriter(
    private val db: FerryDatabase,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    /** 续跑（第 6 节第 4 步）：还没抽取的段落，按阅读顺序。 */
    suspend fun pendingSegments(docId: String): List<Segment> =
        db.segmentDao().getPendingByDocument(docId).map { it.toModel() }

    /**
     * 在一个事务里写入 [batch]。输入不合法、段落不存在或不属于本课、偏移超出原文（UTF-16 码元）或 surface 与原文不符时
     * 抛 [IllegalArgumentException]；纠错链损坏时抛 [IllegalStateException]；约束失败抛 SQLiteConstraintException。
     * 任何一种失败都整批回滚：绑定、术语、义项、纠错快照和 termsExtractedAt 都不变。
     */
    suspend fun submit(batch: TermExtractionBatch): ExtractionResult {
        requireValidBatch(batch)
        return db.writeTransaction {
            val pending = loadPendingTexts(batch)
            if (pending.isNotEmpty()) {
                for (term in batch.terms) {
                    val occurrences = term.occurrences.filter { it.segmentId in pending }
                    if (occurrences.isNotEmpty()) writeTerm(batch.courseId, term, occurrences, pending)
                }
                val marked = db.segmentDao().markExtracted(pending.keys.toList(), now())
                check(marked == pending.size) { "segments changed inside the transaction" }
            }
            val (written, skipped) = batch.segmentIds.partition { it in pending }
            ExtractionResult(written, skipped)
        }
    }

    /** 本批段落都必须存在且属于本课；返回其中尚未抽取的段落 id → 原文。 */
    private suspend fun loadPendingTexts(batch: TermExtractionBatch): Map<String, String> {
        val rows = db.segmentDao().getInCourse(batch.courseId, batch.segmentIds)
        require(rows.size == batch.segmentIds.size) { "batch segments must exist and belong to the course" }
        return rows.filter { it.termsExtractedAt == null }.associate { it.id to it.text }
    }

    private suspend fun writeTerm(
        courseId: String,
        term: ExtractedTerm,
        occurrences: List<TermOccurrence>,
        texts: Map<String, String>
    ) {
        for (o in occurrences) requireWithinText(o, texts.getValue(o.segmentId))
        val existing = db.termDao().findByLemmaKey(courseId, lemmaKey(term.lemma))
        val target = if (existing == null) {
            createTerm(courseId, term, occurrences)
        } else {
            mergeTerm(existing, term, occurrences)
        }
        val confidence = newBindingConfidence(target.chain, target.chosenSenseId, target.modelSenseId, term.confidence)
        val bindings = occurrences.map {
            TermBindingEntity(it.segmentId, target.termId, target.chosenSenseId, it.start, it.end, confidence)
        }
        db.termBindingDao().insertAll(bindings)
        appendToSnapshots(target, bindings, term.confidence)
    }

    /** 新建的术语没有纠错，按 chosen_sense_index 定义项（第 1 节情况 2）。 */
    private suspend fun createTerm(courseId: String, term: ExtractedTerm, occurrences: List<TermOccurrence>): Target {
        val termId = newId()
        val senses = term.senses.map { it.toEntity(newId(), termId) }
        val chosen = senses[term.chosenSenseIndex].id
        val forms = JsonColumns.encodeStrings(occurrences.map { it.surface }.distinct())
        db.termDao().insertTerm(TermEntity(termId, courseId, term.lemma, lemmaKey(term.lemma), forms, chosen))
        db.termDao().insertSenses(senses)
        return Target(termId, chosen, chosen, emptyList())
    }

    /** 已有术语：义项按唯一键复用或新增，surfaceForms 去重并入，绑定用本课的 chosenSenseId。 */
    private suspend fun mergeTerm(
        existing: TermEntity,
        term: ExtractedTerm,
        occurrences: List<TermOccurrence>
    ): Target {
        val senseIds = term.senses.map { s ->
            db.termDao().findSense(existing.id, s.subjectTag, s.translation)?.id
                ?: s.toEntity(newId(), existing.id).also { db.termDao().insertSenses(listOf(it)) }.id
        }
        val forms = JsonColumns.decodeStrings(existing.surfaceFormsJson)
        val merged = (forms + occurrences.map { it.surface }).distinct()
        if (merged != forms) {
            db.termDao().updateTerm(existing.copy(surfaceFormsJson = JsonColumns.encodeStrings(merged)))
        }
        val chain = db.correctionDao().getActiveChain(existing.id).map { it.toModel() }
        requireConsistentChain(chain, existing.chosenSenseId)
        return Target(existing.id, existing.chosenSenseId, senseIds[term.chosenSenseIndex], chain)
    }

    /** 第 5 节第 8 步：链上每个未撤销的 Ci 追加本次每个新绑定的快照；没有纠错时什么都不做。 */
    private suspend fun appendToSnapshots(target: Target, bindings: List<TermBindingEntity>, modelConfidence: Float) {
        if (target.chain.isEmpty()) return
        val perBinding = bindings.map { lateBindingChanges(target.chain, it, target.modelSenseId, modelConfidence) }
        target.chain.forEachIndexed { i, c ->
            db.correctionDao().update(c.copy(changes = c.changes + perBinding.map { it[i] }).toEntity())
        }
    }

    /** 术语写入时的目标：本课义项（绑定用它）、模型选的义项（按唯一键匹配），以及未撤销的纠错链。 */
    private data class Target(
        val termId: String,
        val chosenSenseId: String,
        val modelSenseId: String,
        val chain: List<Correction>
    )
}

/** 偏移按 UTF-16 码元（Kotlin String 下标）对照原文；surface 必须与原文逐字一致，否则绑定会挂到错的文字上。 */
private fun requireWithinText(o: TermOccurrence, text: String) {
    require(o.end <= text.length) { "occurrence end exceeds segment text length" }
    require(text.substring(o.start, o.end) == o.surface) { "occurrence surface does not match segment text" }
}

private fun ExtractedSense.toEntity(id: String, termId: String) =
    SenseEntity(id, termId, subjectTag, translation, gloss, authority.name)
