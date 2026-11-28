package app.ferry.core.database

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.Authority
import app.ferry.core.model.BindingChange
import app.ferry.core.model.Correction
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.TermBinding
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.model.lemmaKey
import kotlinx.coroutines.test.runTest
import org.junit.Before

/** 抽取写入测试的共用夹具：一门课、一份 5 段的文档（已导入、未抽取），以及纠错 / 撤销的测试替身。 */
abstract class ExtractionTestBase : DbTest() {
    protected lateinit var writer: ExtractionWriter
    protected var clock = Fixtures.T0 + 100
    protected val course = Fixtures.course
    protected val doc = Fixtures.document
    protected val segs = Fixtures.segments
    protected val ids = segs.map { it.id }
    private var idSeq = 0

    @Before
    fun setUpExtraction() = runTest {
        writer = ExtractionWriter(db, now = { clock }, newId = { "id-${++idSeq}" })
        db.courseSpaceDao().insert(course.toEntity())
        db.courseSpaceDao().insert(Fixtures.otherCourse.toEntity())
        ImportWriter(db).importDocument(doc, segs)
    }

    protected fun sense(translation: String, authority: Authority = Authority.MODEL) =
        ExtractedSense("ds", translation, "释义：$translation", authority)

    /** Fixtures 的段落原文 "A binary heap stores 𝑥 in slot i." 里，"binary heap" 在 [2, 13)。 */
    protected fun heap(
        vararg segmentIds: String,
        chosen: String = "二叉堆",
        confidence: Float = 0.9f,
        senses: List<String> = listOf("二叉堆", "二元堆"),
        surface: String = "binary heap"
    ) = ExtractedTerm(
        lemma = surface,
        occurrences = segmentIds.map { TermOccurrence(it, 2, 2 + surface.length, surface) },
        senses = senses.map { sense(it) },
        chosenSenseIndex = senses.indexOf(chosen),
        confidence = confidence
    )

    /** 换一个 lemma（业务唯一键），位置和 surface 不变。 */
    protected fun ExtractedTerm.named(lemma: String) = copy(lemma = lemma)

    protected fun batch(segmentIds: List<String>, vararg terms: ExtractedTerm) =
        TermExtractionBatch(course.id, segmentIds, terms.toList())

    protected suspend fun term(lemma: String = "binary heap") =
        db.termDao().findByLemmaKey(course.id, lemmaKey(lemma))?.let { db.termDao().getTerm(it.id) }

    protected suspend fun senseId(translation: String, lemma: String = "binary heap"): String =
        term(lemma)!!.senses.single { it.translation == translation }.id

    protected suspend fun bindings(segmentId: String): List<TermBinding> =
        db.termBindingDao().getBySegment(segmentId).map { it.toModel() }

    protected suspend fun correction(id: String): Correction = db.correctionDao().get(id)!!.toModel()

    protected suspend fun extractedAt(segmentId: String): Long? =
        db.segmentDao().getByDocument(doc.id).single { it.id == segmentId }.termsExtractedAt

    /** 每张表按 rowid 的全部行：用来断言"什么都没改"。 */
    protected fun snapshot(): Map<String, List<String>> = ALL_TABLES.associateWith { table ->
        db.openHelper.readableDatabase.query("SELECT * FROM $table ORDER BY rowid").use { c ->
            buildList {
                while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { c.getString(it) ?: "NULL" })
            }
        }
    }

    /**
     * 测试替身：按 data-model.md 第 5 节第 1–3 步做一次纠错（T-20 实现之前）。
     * 返回新的 Correction.id；[to] 是义项译名，不存在就新建一个 PERSONAL 义项。
     */
    protected suspend fun correct(to: String, seq: Long, lemma: String = "binary heap"): String {
        val t = term(lemma)!!
        val toId = t.senses.firstOrNull { it.translation == to }?.id ?: "personal-$seq".also {
            exec("INSERT INTO sense VALUES ('$it', '${t.id}', 'ds', '$to', 'g', 'PERSONAL')")
        }
        val from = t.chosenSenseId
        val affected = segs.flatMap { bindings(it.id) }.filter { it.termId == t.id && it.senseId == from }
            .map { BindingChange(it.segmentId, it.start, it.end, from, toId, it.confidence, 1f) }
        exec("UPDATE term SET chosenSenseId = '$toId' WHERE id = '${t.id}'")
        exec(
            "UPDATE term_binding SET senseId = '$toId', confidence = 1.0 " +
                "WHERE termId = '${t.id}' AND senseId = '$from'"
        )
        val id = "r-$seq"
        val c = Correction(id, course.id, t.id, from, toId, affected, Fixtures.T0, seq, undone = false)
        db.correctionDao().insert(c.toEntity())
        return id
    }

    /** 测试替身：按第 5 节第 5 步撤销（先确认当前义项等于 after，再按快照还原义项和置信度）。 */
    protected suspend fun undo(correctionId: String) {
        val c = correction(correctionId)
        for (ch in c.changes) {
            val current = bindings(ch.segmentId).single { it.start == ch.start && it.end == ch.end }
            check(current.senseId == ch.afterSenseId) { "binding moved since the correction" }
            exec(
                "UPDATE term_binding SET senseId = '${ch.beforeSenseId}', confidence = ${ch.beforeConfidence} " +
                    "WHERE segmentId = '${ch.segmentId}' AND startIndex = ${ch.start} AND endIndex = ${ch.end}"
            )
        }
        exec("UPDATE term SET chosenSenseId = '${c.fromSenseId}' WHERE id = '${c.termId}'")
        exec("UPDATE correction SET undone = 1 WHERE id = '$correctionId'")
    }
}
