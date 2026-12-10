package app.ferry.importer

import androidx.room.Room
import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.network.ApiFailure
import app.ferry.core.network.ApiResult
import app.ferry.core.network.model.CourseContextDto
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import app.ferry.core.network.model.ExtractedTermDto
import app.ferry.core.network.model.OccurrenceDto
import app.ferry.core.network.model.SenseDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * data-model.md 第 6 节第 2–4 步：按阅读顺序每批最多 40 段调用 `/v1/terms/extract`，每批经 ExtractionWriter 入库；
 * 某批失败时已提交的批次保留，重试只发未抽取的段落；续跑从未抽取的段落接着来。
 */
@RunWith(RobolectricTestRunner::class)
class TermAnalyzerTest {
    private lateinit var db: FerryDatabase
    private val requests = mutableListOf<ExtractRequest>()

    /** 默认后端：每段里出现的 "heap" 都抽成一个术语。 */
    private var respond: (ExtractRequest) -> ApiResult<ExtractResponse> = { ApiResult.Success(heapTerms(it)) }

    @Before
    fun openDb() = runTest {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.courseSpaceDao().insert(CourseSpace("c1", "数据结构", Subject.CS, null, listOf("堆"), 0, 0L).toEntity())
    }

    @After
    fun closeDb() = db.close()

    private suspend fun seed(count: Int) {
        val segments = (0 until count).map { i ->
            val role = if (i == 1) SegmentRole.CODE else SegmentRole.BODY
            Segment("s%03d".format(i), "doc", i, "ch1/p$i", role, "Paragraph $i about a heap.", 1, null, null)
        }
        ImportWriter(db).importDocument(Document("doc", "c1", "ch1", DocSource.PDF_TEXT, "h", 1, 1, 0L), segments)
    }

    private fun analyzer() = TermAnalyzer(
        db.documentDao(),
        db.courseSpaceDao(),
        ExtractionWriter(db, now = { 5L }),
        api = { request ->
            requests += request
            respond(request)
        }
    )

    private suspend fun pendingIds() = db.segmentDao().getPendingByDocument("doc").map { it.id }

    @Test
    fun sendsPendingSegmentsInReadingOrderInBatchesOfForty() = runTest {
        seed(85)
        val progress = mutableListOf<AnalysisProgress>()

        val outcome = analyzer().resume("doc") { progress += it }

        assertEquals(AnalysisOutcome.Complete, outcome)
        assertEquals(listOf(40, 40, 5), requests.map { it.segments.size })
        assertEquals((0 until 85).map { "s%03d".format(it) }, requests.flatMap { r -> r.segments.map { it.id } })
        // 开始前先报一次 0 / 3，界面才能在第一批回来之前显示"正在分析术语"的进度
        assertEquals((0..3).map { AnalysisProgress(it, 3) }, progress)
        assertEquals(emptyList<String>(), pendingIds())
        assertEquals(1, db.termBindingDao().getBySegment("s000").size)
    }

    @Test
    fun requestCarriesCourseContextAndRoles() = runTest {
        seed(3)

        analyzer().resume("doc")

        val request = requests.single()
        assertEquals(CourseContextDto("数据结构", "CS", "", listOf("堆")), request.course)
        assertEquals(listOf("BODY", "CODE", "BODY"), request.segments.map { it.role })
        assertEquals("Paragraph 0 about a heap.", request.segments.first().text)
    }

    @Test
    fun failedBatchKeepsEarlierBatchesAndRetrySendsOnlyPendingSegments() = runTest {
        seed(85)
        respond = { if (requests.size == 2) ApiResult.Failure(ApiFailure.Network("IOException")) else ok(it) }

        val first = analyzer().resume("doc")

        assertEquals(AnalysisOutcome.Failed(AnalysisFailure.OFFLINE), first)
        assertEquals(45, pendingIds().size)
        assertEquals("s040", pendingIds().first())

        requests.clear()
        respond = ::ok
        assertEquals(AnalysisOutcome.Complete, analyzer().resume("doc"))
        assertEquals(listOf(40, 5), requests.map { it.segments.size })
        assertEquals("s040", requests.first().segments.first().id)
    }

    /** 用户在阅读页点"取消"（T-15c）：等第二批时协程被取消，第一批已提交的保留，再续跑只发剩下的段落。 */
    @Test
    fun cancellingWhileABatchIsInFlightKeepsCommittedBatches() = runTest {
        seed(85)
        val secondSent = CompletableDeferred<Unit>()
        val never = CompletableDeferred<ApiResult<ExtractResponse>>()
        val hanging = TermAnalyzer(db.documentDao(), db.courseSpaceDao(), ExtractionWriter(db, now = { 5L })) { r ->
            requests += r
            if (requests.size == 2) {
                secondSent.complete(Unit)
                never.await()
            } else {
                ok(r)
            }
        }

        val job = launch { hanging.resume("doc") }
        secondSent.await()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertEquals(45, pendingIds().size)
        assertEquals("s040", pendingIds().first())

        requests.clear()
        assertEquals(AnalysisOutcome.Complete, analyzer().resume("doc"))
        assertEquals(listOf(40, 5), requests.map { it.segments.size })
    }

    @Test
    fun resumingACompletedDocumentSendsNothing() = runTest {
        seed(3)
        analyzer().resume("doc")
        requests.clear()
        val progress = mutableListOf<AnalysisProgress>()

        assertEquals(AnalysisOutcome.Complete, analyzer().resume("doc") { progress += it })
        assertTrue(requests.isEmpty())
        assertTrue(progress.isEmpty())
    }

    @Test
    fun failuresAreClassifiedForTheReader() = runTest {
        val cases = mapOf(
            ApiFailure.Network("SocketTimeoutException") to AnalysisFailure.OFFLINE,
            ApiFailure.UpstreamUnavailable to AnalysisFailure.OFFLINE,
            ApiFailure.Unauthorized to AnalysisFailure.UNAUTHORIZED,
            ApiFailure.RateLimited(retryAfterSeconds = 120) to AnalysisFailure.BUSY,
            ApiFailure.BadRequest("too many segments") to AnalysisFailure.REJECTED,
            ApiFailure.ContentBlocked to AnalysisFailure.REJECTED,
            ApiFailure.Unexpected(500, null) to AnalysisFailure.REJECTED
        )
        seed(2)
        for ((failure, expected) in cases) {
            respond = { ApiResult.Failure(failure) }
            assertEquals(failure.toString(), AnalysisOutcome.Failed(expected), analyzer().resume("doc"))
            assertEquals(2, pendingIds().size)
        }
    }

    @Test
    fun contractViolationsRejectTheWholeBatchWithoutWriting() = runTest {
        seed(2)
        val violations = listOf<(ExtractRequest) -> ExtractResponse>(
            // 未知的 authority
            { heapTerms(it, authority = "SEED") },
            // surface 与原文切片不一致
            { heapTerms(it, surface = "heaps") },
            // 偏移超出原文
            { heapTerms(it, shift = 100) },
            // 出现位置指向本批之外的段落
            { r -> heapTerms(r).let { it.copy(terms = it.terms.map(::moveToOtherSegment)) } }
        )
        for (violation in violations) {
            respond = { ApiResult.Success(violation(it)) }
            assertEquals(AnalysisOutcome.Failed(AnalysisFailure.REJECTED), analyzer().resume("doc"))
            assertEquals(2, pendingIds().size)
            assertTrue(db.termBindingDao().getBySegment("s000").isEmpty())
        }
    }

    @Test
    fun missingDocumentIsAFailureNotACrash() = runTest {
        assertEquals(AnalysisOutcome.Failed(AnalysisFailure.REJECTED), analyzer().resume("nope"))
        assertTrue(requests.isEmpty())
    }

    private fun moveToOtherSegment(term: ExtractedTermDto) =
        term.copy(occurrences = listOf(term.occurrences.first().copy(segmentId = "elsewhere")))

    private fun ok(request: ExtractRequest): ApiResult<ExtractResponse> = ApiResult.Success(heapTerms(request))

    private fun heapTerms(
        request: ExtractRequest,
        authority: String = "STANDARD",
        surface: String = "heap",
        shift: Int = 0
    ): ExtractResponse {
        val occurrences = request.segments.filter { it.role != "CODE" }.map { s ->
            val start = s.text.indexOf("heap") + shift
            OccurrenceDto(s.id, start, start + 4, surface)
        }
        val term = ExtractedTermDto("heap", occurrences, listOf(SenseDto("ds", "堆", "", authority)), 0, 0.95)
        return ExtractResponse(listOf(term).filter { it.occurrences.isNotEmpty() }, "model-x", "extract.v1")
    }
}
