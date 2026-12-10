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
import app.ferry.core.network.FerryJson
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 用一份录下来的真实 `/v1/terms/extract` 响应（[RealExtractRecorder]）核对客户端这一侧（T-15 转入用例）：
 * 每个出现位置的 surface 与请求原文按 UTF-16 偏移切出来的片段逐字相同；全部义项的 authority 都认得；
 * 整批能经 ExtractionWriter 写入，每段都标为已抽取、每个出现位置都成为一条绑定。
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class RealExtractResponseTest(private val dir: String) {
    private lateinit var db: FerryDatabase
    private lateinit var request: ExtractRequest
    private lateinit var response: ExtractResponse

    @Before
    fun load() {
        val requestJson = resource("request.json")
        val responseJson = resource("response.json")
        assumeTrue("还没有录制 $dir/（见 RealExtractRecorder）", requestJson != null && responseJson != null)
        request = FerryJson.decodeFromString(ExtractRequest.serializer(), requestJson!!)
        response = FerryJson.decodeFromString(ExtractResponse.serializer(), responseJson!!)
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() {
        if (::db.isInitialized) db.close()
    }

    private fun resource(name: String): String? =
        javaClass.getResourceAsStream("/$dir/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }

    /**
     * 特殊 Unicode 那份录制（T-15c）：原文里确实有连字、组合字符和补充平面字符，否则核对的不是想核对的情况；
     * 并且至少有一个出现位置排在补充平面字符之后——UTF-16 偏移和码点偏移在那里才不同，切片核对才有意义。
     *
     * 已知缺口（12/10 录制查出，本人决定记待办、不在本任务修后端）：含连字、组合字符、长破折号的术语
     * （如 max-ﬂow、naïve、red–black tree）一个都没进响应，red–black tree 只剩 tree。推测是模型交回规范化后的写法，
     * 服务端按字面在原文里定位不到而丢弃。所以这里不要求 surface 本身含非 ASCII 字符；修好后端后应加回这条断言。
     */
    @Test
    fun unicodeRecordingReallyContainsTheSpecialCharacters() {
        assumeTrue(dir == UNICODE_DIR)
        val text = request.segments.joinToString("") { it.text }
        assertTrue("缺连字", text.any { it in LIGATURES })
        assertTrue("缺组合字符", text.any { Character.getType(it) == Character.NON_SPACING_MARK.toInt() })
        assertTrue("缺补充平面字符", text.any { it.isHighSurrogate() })
        val texts = request.segments.associate { it.id to it.text }
        val afterSurrogate = response.terms.flatMap { it.occurrences }.any { o ->
            texts.getValue(o.segmentId).take(o.start).any { it.isHighSurrogate() }
        }
        assertTrue("没有出现位置排在补充平面字符之后，UTF-16 偏移没有被核对到", afterSurrogate)
    }

    @Test
    fun everySurfaceEqualsTheUtf16SliceOfTheRequestText() {
        val texts = request.segments.associate { it.id to it.text }
        val mismatches = response.terms.flatMap { it.occurrences }.filter { o ->
            val text = texts[o.segmentId]
            text == null || o.end > text.length || text.substring(o.start, o.end) != o.surface
        }
        // 只报位置，不报原文
        assertEquals(emptyList<String>(), mismatches.map { "${it.segmentId}@${it.start}-${it.end}" })
    }

    @Test
    fun wholeBatchIsWrittenThroughTheExtractionWriter() = runTest {
        db.courseSpaceDao().insert(CourseSpace("record", "数据结构", Subject.CS, null, emptyList(), 0, 0L).toEntity())
        val segments = request.segments.mapIndexed { i, s ->
            Segment(s.id, "doc", i, "p$i", SegmentRole.valueOf(s.role), s.text, 1, null, null)
        }
        ImportWriter(db).importDocument(Document("doc", "record", "ch", DocSource.PDF_TEXT, "h", 1, 1, 0L), segments)

        val batch = response.toBatch("record", segments.map { it.id })
        assertNotNull("authority 有认不出的值", batch)
        val result = ExtractionWriter(db).submit(checkNotNull(batch))

        assertEquals(segments.map { it.id }, result.written)
        assertEquals(emptyList<String>(), db.segmentDao().getPendingByDocument("doc").map { it.id })
        val bindings = segments.sumOf { db.termBindingDao().getBySegment(it.id).size }
        assertEquals(response.terms.sumOf { it.occurrences.size }, bindings)
    }

    companion object {
        /** 自拟特殊 Unicode 原文的那份录制（RealExtractRecorder 的 FERRY_RECORD_SYNTHETIC 模式）。 */
        const val UNICODE_DIR = "extract-real-unicode"
        private val LIGATURES = '\uFB00'..'\uFB06'

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun dirs(): List<Array<Any>> = listOf(arrayOf("extract-real"), arrayOf(UNICODE_DIR))
    }
}
