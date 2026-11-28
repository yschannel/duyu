package app.ferry.core.database

import app.ferry.core.database.entity.requireConfidence
import app.ferry.core.database.entity.requireRange
import app.ferry.core.model.Authority
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.lemmaKey

/**
 * 抽取只会给出这两种来源（backend-api.md 第 2 节：先查种子词库 STANDARD，没有才由模型给 MODEL）。
 * PERSONAL 只由用户纠错产生（data-model.md 第 5 节第 1 步），优先级最高，不能由模型输出冒充；
 * 本课已有的 PERSONAL / COURSE 义项仍按唯一键正常复用，复用时不改它的 authority。
 */
private val EXTRACTED_AUTHORITIES = setOf(Authority.STANDARD, Authority.MODEL)

/**
 * 开事务之前就能判断的输入检查（只看这一批本身，不看数据库）；不满足就抛 [IllegalArgumentException]，什么都不写。
 * 要对照段落原文的检查（end ≤ text.length、surface 与原文一致、段落存在且属于本课）在事务里做，见 ExtractionWriter。
 */
internal fun requireValidBatch(batch: TermExtractionBatch) {
    require(batch.segmentIds.toSet().size == batch.segmentIds.size) { "batch segment ids must be distinct" }
    val inBatch = batch.segmentIds.toSet()
    for (term in batch.terms) {
        require(lemmaKey(term.lemma).isNotEmpty()) { "term lemma must not be blank" }
        require(term.chosenSenseIndex in term.senses.indices) { "chosen sense index out of range" }
        val keys = term.senses.map { it.subjectTag to it.translation }
        require(keys.toSet().size == keys.size) { "senses of one term must have distinct (subjectTag, translation)" }
        require(term.senses.all { it.authority in EXTRACTED_AUTHORITIES }) {
            "extracted senses must be STANDARD or MODEL"
        }
        requireConfidence(term.confidence, "extracted confidence")
        for (o in term.occurrences) {
            require(o.segmentId in inBatch) { "occurrence segment is not part of the batch" }
            requireRange(o.start, o.end, "occurrence range")
        }
    }
    // 绑定的主键是 (segmentId, start, end)：同一位置不能有两个术语
    val positions = batch.terms.flatMap { t -> t.occurrences.map { Triple(it.segmentId, it.start, it.end) } }
    require(positions.toSet().size == positions.size) { "two occurrences share one position" }
}
