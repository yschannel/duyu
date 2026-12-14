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
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import app.ferry.core.model.TermUsage
import app.ferry.core.model.Translation
import app.ferry.core.network.ApiFailure
import app.ferry.core.network.model.BindingDto
import app.ferry.core.network.model.SegmentResultDto
import app.ferry.core.network.model.SuspectFlagDto
import app.ferry.core.network.model.TermUsageDto
import app.ferry.core.network.model.TranslateRequest
import app.ferry.core.network.model.UsageDto
import app.ferry.core.network.stream.TranslateEvent
import app.ferry.term.DaoTermCardSource
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 译文的请求与缓存（data-model.md 第 3 节、backend-api.md 第 3 节）。
 * 只经公开写入路径造数据；读回用阅读页实际用的 DaoReaderSource。
 */
@RunWith(RobolectricTestRunner::class)
class TranslationRepositoryTest {
    private lateinit var db: FerryDatabase
    private val requests = mutableListOf<TranslateRequest>()
    private var events: List<TranslateEvent> = emptyList()

    private val course = "course-1"
    private val doc = "doc-1"
    private val heapText = "binary heap is a tree"

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDb() = db.close()

    private fun repository() = TranslationRepository(db, api = { request ->
        requests += request
        flowOf(*events.toTypedArray())
    }, now = { 42L })

    private fun reader() = with(db) {
        DaoReaderSource(
            documentDao(),
            segmentDao(),
            termBindingDao(),
            translationDao(),
            masteryDao(),
            DaoTermCardSource(termDao())
        )
    }

    private suspend fun seed(vararg texts: String) {
        db.courseSpaceDao().insert(CourseSpace(course, "DS", Subject.CS, null, emptyList(), 0L, 0L).toEntity())
        val segments = texts.mapIndexed { i, t ->
            Segment("s$i", doc, i, "ch1/p$i", SegmentRole.BODY, t, 1, null, null)
        }
        ImportWriter(db).importDocument(Document(doc, course, "ch1", DocSource.PDF_TEXT, "hash", 1, 1, 0L), segments)
    }

    /** 标为已抽取；[heapIn] 的段落在 0..11（"binary heap"）上绑定术语 t1 / 义项 s1，置信度 0.9。 */
    private suspend fun extract(ids: List<String>, heapIn: List<String> = emptyList()) {
        val fixedIds = ArrayDeque(listOf("t1", "s1"))
        val term = ExtractedTerm(
            lemma = "binary heap",
            occurrences = heapIn.map { TermOccurrence(it, 0, 11, "binary heap") },
            senses = listOf(ExtractedSense("ds", "二叉堆", "数据结构", Authority.STANDARD)),
            chosenSenseIndex = 0,
            confidence = 0.9f
        )
        ExtractionWriter(db, newId = { fixedIds.removeFirst() })
            .submit(TermExtractionBatch(course, ids, if (heapIn.isEmpty()) emptyList() else listOf(term)))
    }

    private fun result(
        id: String,
        text: String = "二叉堆是一棵树",
        flags: List<SuspectFlagDto> = emptyList(),
        confidence: Double = 0.9
    ) = TranslateEvent.Segment(
        SegmentResultDto(
            segmentId = id,
            text = text,
            termUsage = listOf(TermUsageDto("t1", "binary heap", "二叉堆", matched = true)),
            flags = flags,
            confidence = confidence,
            modelId = "model-x",
            promptVersion = "translate.v1"
        )
    )

    private val done = TranslateEvent.Done(UsageDto(1, 1), 0)

    private suspend fun currentFingerprint(id: String): String =
        bindingFingerprint(db.termBindingDao().getBySegment(id).map { it.toModel() })

    private suspend fun stored(id: String): Translation? =
        db.translationDao().get(id, currentFingerprint(id))?.toModel()

    @Test
    fun `黄金值：请求里的绑定、写入的指纹、读回的译文对得上`() = runTest {
        seed(heapText)
        extract(listOf("s0"), heapIn = listOf("s0"))
        events = listOf(result("s0"), done)

        val outcomes = repository().translate(doc, listOf("s0")).toList()

        val binding = requests.single().segments.single().bindings.single()
        // 置信度按 Float 的十进制写法发出（0.9，而不是 0.8999999761581421）
        assertEquals(BindingDto("t1", "binary heap", 0, 11, "二叉堆", "STANDARD", 0.9), binding)
        assertEquals("zh-CN", requests.single().targetLang)
        // 与 BindingFingerprintTest 的"高置信度"一条是同一组输入，期望值由 Python 独立算出
        assertEquals("4f817c6f5cc6e80a", db.translationDao().get("s0", "4f817c6f5cc6e80a")?.bindingFingerprint)
        val ready = reader().load(doc).single().translation as ParagraphTranslation.Ready
        assertEquals("二叉堆是一棵树", ready.text)
        assertEquals(listOf(TermUsage("t1", "binary heap", "二叉堆", true)), ready.termUsage)
        assertEquals(listOf(SegmentOutcome.Translated("s0", "4f817c6f5cc6e80a", ready)), outcomes)
    }

    @Test
    fun `未抽取的段落不发请求；全部未抽取时不调接口`() = runTest {
        seed("one", "two")
        extract(listOf("s1"))
        events = listOf(result("s1"), done)

        repository().translate(doc, listOf("s0", "s1")).toList()
        assertEquals(listOf("s1"), requests.single().segments.map { it.id })

        requests.clear()
        assertEquals(emptyList<SegmentOutcome>(), repository().translate(doc, listOf("s0")).toList())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `已经有当前指纹下的译文时直接给出，不再请求`() = runTest {
        seed("plain")
        extract(listOf("s0"))
        events = listOf(result("s0"), done)
        repository().translate(doc, listOf("s0")).toList()
        requests.clear()

        val again = repository().translate(doc, listOf("s0")).toList()

        assertTrue(requests.isEmpty())
        assertTrue(again.single() is SegmentOutcome.Translated)
    }

    @Test
    fun `段落级 CONTENT_BLOCKED 标为无法翻译，其余段落照常`() = runTest {
        seed("one", "two")
        extract(listOf("s0", "s1"))
        events = listOf(TranslateEvent.SegmentError("s0", "CONTENT_BLOCKED"), result("s1"), done)

        val outcomes = repository().translate(doc, listOf("s0", "s1")).toList()

        assertEquals(SegmentOutcome.Blocked("s0"), outcomes[0])
        assertTrue(outcomes[1] is SegmentOutcome.Translated)
        assertNull(stored("s0"))
    }

    @Test
    fun `整批 422 全部标为无法翻译；连不上或 503 全部标为暂时无法翻译；都不写库`() = runTest {
        seed("one", "two")
        extract(listOf("s0", "s1"))
        val cases = mapOf(
            ApiFailure.ContentBlocked to ::blocked,
            ApiFailure.Network("SocketTimeoutException") to ::unavailable,
            ApiFailure.UpstreamUnavailable to ::unavailable,
            ApiFailure.Unauthorized to ::unavailable
        )
        for ((failure, expected) in cases) {
            events = listOf(TranslateEvent.Failed(failure))
            val outcomes = repository().translate(doc, listOf("s0", "s1")).toList()
            assertEquals("$failure", listOf(expected("s0"), expected("s1")), outcomes)
        }
        assertNull(stored("s0"))
    }

    @Test
    fun `流中断、缺 done、坏行：已到的照常，没到的标为暂时无法翻译`() = runTest {
        seed("one", "two", "three")
        extract(listOf("s0", "s1", "s2"))
        val endings = listOf(TranslateEvent.Interrupted(1), TranslateEvent.MissingDone)
        for (ending in endings) {
            events = listOf(result("s0"), TranslateEvent.Malformed(2, "s1"), ending)
            val outcomes = repository().translate(doc, listOf("s0", "s1", "s2")).toList()
            assertTrue(outcomes[0] is SegmentOutcome.Translated)
            assertEquals(listOf(unavailable("s1"), unavailable("s2")), outcomes.drop(1))
        }
    }

    @Test
    fun `重复的结果和请求外的段落忽略`() = runTest {
        seed("one", "two")
        extract(listOf("s0", "s1"))
        events = listOf(result("s0", "第一次"), result("s0", "第二次"), result("zz"), done)

        val outcomes = repository().translate(doc, listOf("s0")).toList()

        assertEquals(1, outcomes.size)
        assertEquals("第一次", stored("s0")?.text)
    }

    @Test
    fun `未知疑点 kind：照样展示并计入疑点数，但不写缓存`() = runTest {
        seed("one")
        extract(listOf("s0"))
        val unknown = SuspectFlagDto("FUTURE_KIND", 0, 3, null, null, "新规则", emptyList())
        events = listOf(result("s0", flags = listOf(unknown)), done)

        val outcome = repository().translate(doc, listOf("s0")).toList().single() as SegmentOutcome.Translated

        assertEquals(1, outcome.translation.suspectCount)
        assertNull(stored("s0"))
    }

    @Test
    fun `不合契约的结果（疑点越界）不展示、不写库，标为暂时无法翻译`() = runTest {
        seed("one")
        extract(listOf("s0"))
        val outOfRange = SuspectFlagDto("TERM_MISMATCH", 0, 99, null, null, "越界", emptyList())
        events = listOf(result("s0", flags = listOf(outOfRange)), done)

        assertEquals(listOf(unavailable("s0")), repository().translate(doc, listOf("s0")).toList())
        assertNull(stored("s0"))
    }

    @Test
    fun `置信度越界（含转 Float 后会被舍入回界内的值）不展示、不写库，标为暂时无法翻译`() = runTest {
        // 1.00000001 转 Float 是 1.0f，-1e-50 转 Float 是 -0.0f：必须在转换前按原始 Double 检查
        for (bad in listOf(1.00000001, -1e-50, 1.5)) {
            db.clearAllTables()
            seed("one")
            extract(listOf("s0"))
            events = listOf(result("s0", confidence = bad), done)

            val outcomes = repository().translate(doc, listOf("s0")).toList()
            assertEquals("confidence=$bad", listOf(unavailable("s0")), outcomes)
            assertNull("confidence=$bad", stored("s0"))
        }
    }

    @Test
    fun `同一段两次请求先后写入：不报错，保留先写的那份`() = runTest {
        seed("one")
        extract(listOf("s0"))
        val fingerprint = currentFingerprint("s0")
        // 请求发出之后、结果到达之前，另一次请求先把同一个 (segmentId, fingerprint) 写进了库
        val racing = TranslationRepository(db, api = { _ ->
            flow {
                val first = Translation(
                    "s0", fingerprint, "先到的", emptyList(), emptyList(), 0.8f, "m", "translate.v1", false, 1L
                )
                db.translationDao().insert(first.toEntity())
                emit(result("s0", "后到的"))
                emit(done)
            }
        }, now = { 42L })

        val outcome = racing.translate(doc, listOf("s0")).toList().single() as SegmentOutcome.Translated

        assertEquals("先到的", outcome.translation.text)
        assertEquals("先到的", stored("s0")?.text)
    }

    private fun blocked(id: String): SegmentOutcome = SegmentOutcome.Blocked(id)

    private fun unavailable(id: String): SegmentOutcome = SegmentOutcome.Unavailable(id)
}
