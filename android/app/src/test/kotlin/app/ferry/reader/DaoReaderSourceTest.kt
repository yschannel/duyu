package app.ferry.reader

import androidx.room.Room
import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.domain.translation.bindingFingerprint
import app.ferry.core.model.Authority
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.ExtractedSense
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.Mastery
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.model.TermState
import app.ferry.core.model.Translation
import app.ferry.term.DaoTermCardSource
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 只经公开的写入路径造数据（ImportWriter、ExtractionWriter、TranslationDao），读路径就是阅读页实际用的那条。
 * data-model.md 第 3 节：译文能不能用，只看 bindingFingerprint 是否等于段落当前指纹。
 */
@RunWith(RobolectricTestRunner::class)
class DaoReaderSourceTest {
    private lateinit var db: FerryDatabase
    private lateinit var source: DaoReaderSource

    private val course = "course-1"
    private val doc = "doc-1"

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        source = with(db) {
            DaoReaderSource(
                documentDao(),
                segmentDao(),
                termBindingDao(),
                translationDao(),
                masteryDao(),
                DaoTermCardSource(termDao())
            )
        }
    }

    @After
    fun closeDb() = db.close()

    private fun segment(id: String, order: Int, text: String) =
        Segment(id, doc, order, "ch1/p$order", SegmentRole.BODY, text, 1, null, null)

    private fun translation(segmentId: String, fingerprint: String, text: String) = Translation(
        segmentId, fingerprint, text, emptyList(), emptyList(), 0.9f, "model-x", "translate.v1", false, 0L
    )

    private suspend fun seed(segments: List<Segment>) {
        db.courseSpaceDao().insert(CourseSpace(course, "DS", Subject.CS, null, emptyList(), 0L, 0L).toEntity())
        ImportWriter(db).importDocument(
            Document(doc, course, "ch1", DocSource.PDF_TEXT, "hash", 1, 1, 0L),
            segments
        )
    }

    /** 把 [ids] 标为已抽取；[heapIn] 里的段落在 0..4（"heaps"）上绑定一个术语。 */
    private suspend fun extract(ids: List<String>, heapIn: List<String> = emptyList(), confidence: Float = 0.9f) {
        val term = ExtractedTerm(
            lemma = "heap",
            occurrences = heapIn.map { TermOccurrence(it, 0, 5, "heaps") },
            senses = listOf(ExtractedSense("ds", "堆", "数据结构", Authority.STANDARD)),
            chosenSenseIndex = 0,
            confidence = confidence
        )
        ExtractionWriter(
            db
        ).submit(TermExtractionBatch(course, ids, if (heapIn.isEmpty()) emptyList() else listOf(term)))
    }

    private suspend fun currentFingerprint(segmentId: String): String =
        bindingFingerprint(db.termBindingDao().getBySegment(segmentId).map { it.toModel() })

    @Test
    fun paragraphsComeInReadingOrder() = runTest {
        seed(listOf(segment("b", 1, "second"), segment("a", 0, "first"), segment("c", 2, "third")))
        assertEquals(listOf("first", "second", "third"), source.load(doc).map { it.text })
    }

    @Test
    fun notYetExtractedSegmentIsAnalyzingEvenIfAnEmptyFingerprintTranslationExists() = runTest {
        seed(listOf(segment("a", 0, "heaps are trees")))
        // 未抽取时绑定集合为空只是"还没准备好"：空指纹下的译文不能拿来用（第 3 节）
        db.translationDao().insert(translation("a", bindingFingerprint(emptyList()), "不该显示").toEntity())
        assertEquals(ParagraphTranslation.Analyzing, source.load(doc).single().translation)
    }

    @Test
    fun translationUnderCurrentFingerprintIsReady() = runTest {
        seed(listOf(segment("a", 0, "heaps are trees")))
        extract(listOf("a"), heapIn = listOf("a"))
        db.translationDao().insert(translation("a", currentFingerprint("a"), "堆是树").toEntity())
        val ready = source.load(doc).single().translation as ParagraphTranslation.Ready
        assertEquals("堆是树", ready.text)
        assertEquals("model-x", ready.modelId)
        assertEquals("translate.v1", ready.promptVersion)
    }

    @Test
    fun extractedSegmentWithoutTermsUsesTheEmptyFingerprint() = runTest {
        seed(listOf(segment("a", 0, "plain prose")))
        extract(listOf("a"))
        db.translationDao().insert(translation("a", bindingFingerprint(emptyList()), "普通文字").toEntity())
        assertEquals("普通文字", (source.load(doc).single().translation as ParagraphTranslation.Ready).text)
    }

    @Test
    fun translationUnderStaleFingerprintIsNotShown() = runTest {
        seed(listOf(segment("a", 0, "heaps are trees")))
        extract(listOf("a"), heapIn = listOf("a"))
        // 绑定之前（空集合）的指纹：段落现在有一个绑定，指纹已经变了
        db.translationDao().insert(translation("a", bindingFingerprint(emptyList()), "旧译文").toEntity())
        assertEquals(ParagraphTranslation.Pending, source.load(doc).single().translation)
    }

    @Test
    fun suspectFlagsAreCounted() = runTest {
        seed(listOf(segment("a", 0, "heaps are trees")))
        extract(listOf("a"))
        val flagged = translation("a", bindingFingerprint(emptyList()), "堆是树").copy(
            flags = listOf(SuspectFlag(SuspectKind.NUMBER, 0, 5, 0, 1, "数字", emptyList()))
        )
        db.translationDao().insert(flagged.toEntity())
        assertEquals(1, (source.load(doc).single().translation as ParagraphTranslation.Ready).suspectCount)
    }

    @Test
    fun boundTermsAndPageComeWithTheParagraph() = runTest {
        seed(listOf(segment("a", 0, "heaps are trees"), segment("b", 1, "plain")))
        extract(listOf("a", "b"), heapIn = listOf("a"))
        val (a, b) = source.load(doc)
        val termId = db.termBindingDao().getBySegment("a").single().termId
        assertEquals(listOf(TermSpan(termId, 0, 5, gloss = "堆")), a.terms)
        assertEquals(1, a.page)
        assertEquals(emptyList<TermSpan>(), b.terms)
    }

    /** 第 7 节第 6 条：段内绑定按 termId 去重后逐个查 MasteryDao；没有记录按 UNSEEN（未掌握）。 */
    @Test
    fun unmasteredTermsCountEachTermOnceAndTreatMissingMasteryAsUnseen() = runTest {
        seed(listOf(segment("a", 0, "heaps heaps"), segment("b", 1, "heaps"), segment("c", 2, "plain")))
        // a 里同一个术语出现两次：去重后只算一个
        val term = ExtractedTerm(
            lemma = "heap",
            occurrences = listOf(TermOccurrence("a", 0, 5, "heaps"), TermOccurrence("a", 6, 11, "heaps")),
            senses = listOf(ExtractedSense("ds", "堆", "数据结构", Authority.STANDARD)),
            chosenSenseIndex = 0,
            confidence = 0.9f
        )
        ExtractionWriter(db).submit(TermExtractionBatch(course, listOf("a", "c"), listOf(term)))
        val (a, b, c) = source.load(doc)
        assertEquals(1, a.unmasteredTerms)
        assertEquals("还没抽取：算不出", null, b.unmasteredTerms)
        assertEquals(0, c.unmasteredTerms)
    }

    /** 每个 TermState 单独开一个库：MasteryDao.insert 不覆盖已有记录。FAMILIAR 起算掌握（T-17）。 */
    @Test
    fun masteredTermsAreNotCounted() {
        val expected = mapOf(
            TermState.UNSEEN to 1,
            TermState.SEEN to 1,
            TermState.KNOWN to 1,
            TermState.FAMILIAR to 0,
            TermState.USABLE to 0
        )
        for ((state, count) in expected) {
            closeDb()
            openDb()
            runTest {
                seed(listOf(segment("a", 0, "heaps are trees")))
                extract(listOf("a"), heapIn = listOf("a"))
                val termId = db.termBindingDao().getBySegment("a").single().termId
                db.masteryDao().insert(Mastery(termId, state, null, null, null).toEntity())
                assertEquals("$state", count, source.load(doc).single().unmasteredTerms)
            }
        }
    }

    /** L2 注音：未掌握（无记录按 UNSEEN）的术语带本课译名，和术语卡同源（采用义项的译名）；掌握了的不带。 */
    @Test
    fun unmasteredTermsCarryTheCourseTranslationAsGloss() {
        val expected = mapOf(null to "堆", TermState.KNOWN to "堆", TermState.FAMILIAR to null, TermState.USABLE to null)
        for ((state, gloss) in expected) {
            closeDb()
            openDb()
            runTest {
                seed(listOf(segment("a", 0, "heaps are trees")))
                extract(listOf("a"), heapIn = listOf("a"))
                val termId = db.termBindingDao().getBySegment("a").single().termId
                state?.let { db.masteryDao().insert(Mastery(termId, it, null, null, null).toEntity()) }
                assertEquals("$state", listOf(TermSpan(termId, 0, 5, gloss)), source.load(doc).single().terms)
            }
        }
    }

    @Test
    fun titleComesFromTheDocument() = runTest {
        seed(emptyList())
        assertEquals("ch1", source.title(doc))
    }

    @Test
    fun missingDocumentLoadsNothing() = runTest {
        assertEquals(emptyList<ReaderParagraph>(), source.load("nope"))
        assertEquals(null, source.title("nope"))
    }
}
