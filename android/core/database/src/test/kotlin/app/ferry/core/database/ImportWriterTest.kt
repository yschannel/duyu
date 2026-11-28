package app.ferry.core.database

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.BBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** data-model.md 第 6 节"导入的提交单元"第 1 步，以及第 1 节 Document 的业务唯一键。 */
@RunWith(RobolectricTestRunner::class)
class ImportWriterTest : DbTest() {
    private lateinit var writer: ImportWriter
    private val doc = Fixtures.document
    private val segments = Fixtures.segments

    @Before
    fun setUp() = runTest {
        writer = ImportWriter(db)
        db.courseSpaceDao().insert(Fixtures.course.toEntity())
        db.courseSpaceDao().insert(Fixtures.otherCourse.toEntity())
    }

    @Test
    fun firstImportWritesDocumentAndAllSegmentsUnextracted() = runTest {
        assertEquals(ImportResult.Created(doc.id), writer.importDocument(doc, segments))
        assertEquals(doc, db.documentDao().get(doc.id)?.toModel())
        val stored = db.segmentDao().getByDocument(doc.id).map { it.toModel() }
        assertEquals(segments, stored)
        assertEquals(true, stored.all { it.termsExtractedAt == null })
    }

    @Test
    fun reimportSameKeyOpensExistingDocumentAndWritesNothing() = runTest {
        writer.importDocument(doc, segments)
        val again = doc.copy(id = "d-new", title = "renamed", importedAt = doc.importedAt + 1000)
        val result = writer.importDocument(again, segments.map { it.copy(docId = again.id) })
        assertEquals(ImportResult.Existing(doc.id), result)
        assertEquals(1L, count("document"))
        assertEquals(segments.size.toLong(), count("segment"))
        assertEquals(doc, db.documentDao().get(doc.id)?.toModel())
    }

    @Test
    fun otherCourseOrParserVersionIsAnotherDocument() = runTest {
        writer.importDocument(doc, segments)
        val inOtherCourse = doc.copy(id = "d-2", courseId = Fixtures.otherCourse.id)
        val newParser = doc.copy(id = "d-3", parserVersion = 2)
        for ((d, prefix) in listOf(inOtherCourse to "b", newParser to "c")) {
            val segs = segments.indices.map { Fixtures.segment(it, docId = d.id, prefix = prefix) }
            assertEquals(ImportResult.Created(d.id), writer.importDocument(d, segs))
        }
        assertEquals(3L, count("document"))
        assertEquals(3L * segments.size, count("segment"))
    }

    @Test
    fun findDocumentUsesTheBusinessKey() = runTest {
        writer.importDocument(doc, segments)
        assertEquals(doc, writer.findDocument(doc.courseId, doc.contentHash, doc.parserVersion))
        assertNull(writer.findDocument(doc.courseId, doc.contentHash, 2))
        assertNull(writer.findDocument(Fixtures.otherCourse.id, doc.contentHash, 1))
    }

    @Test
    fun failureMidTransactionWritesNothing() = runTest {
        val duplicated = segments + segments.last()
        assertConstraintFails { writer.importDocument(doc, duplicated) }
        assertEquals(0L, count("document"))
        assertEquals(0L, count("segment"))
    }

    @Test
    fun rejectsSegmentsThatDoNotBelongOrAreAlreadyExtracted() = runTest {
        val bad = listOf(
            segments + Fixtures.segment(9, docId = "elsewhere"),
            segments.mapIndexed { i, s -> if (i == 2) s.copy(termsExtractedAt = 1L) else s }
        )
        for (segs in bad) {
            try {
                writer.importDocument(doc, segs)
                fail("expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                assertEquals(0L, count("document"))
            }
        }
        assertEquals(0L, count("segment"))
    }

    /** 坏坐标不能落库：否则读回时报错，而同一业务键重导只会返回 Existing，坏记录再也换不掉。 */
    @Test
    fun nonFiniteBBoxIsRejectedAndLeavesTheKeyFree() = runTest {
        val bad = segments.mapIndexed { i, s -> if (i == 1) s.copy(bbox = BBox(Float.NaN, 1f, 2f, 3f)) else s }
        try {
            writer.importDocument(doc, bad)
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertEquals(0L, count("document"))
            assertEquals(0L, count("segment"))
        }
        assertEquals(ImportResult.Created(doc.id), writer.importDocument(doc, segments))
        assertEquals(segments, db.segmentDao().getByDocument(doc.id).map { it.toModel() })
    }

    /** issue #30 评论第 2 条：两个协程同时导入同一个业务唯一键，只有一次真正写入。 */
    @Test
    fun concurrentImportsOfTheSameKeyCreateOnce() = runBlocking {
        val other = doc.copy(id = "d-concurrent")
        val inputs = listOf(doc to segments, other to segments.indices.map { Fixtures.segment(it, other.id, "b") })
        val results = inputs.map { (d, s) -> async(Dispatchers.Default) { writer.importDocument(d, s) } }.awaitAll()
        val created = results.filterIsInstance<ImportResult.Created>()
        assertEquals(1, created.size)
        assertEquals(listOf(ImportResult.Existing(created.single().docId)), results - created.toSet())
        assertEquals(1L, count("document"))
        assertEquals(segments.size.toLong(), count("segment"))
        // 留下的是赢家那一份完整的段落
        assertEquals(segments.size, db.segmentDao().getByDocument(created.single().docId).size)
    }
}
