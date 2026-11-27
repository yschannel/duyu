package app.ferry.core.database

import android.database.sqlite.SQLiteException
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.Sense
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** data-model.md 第 6 节"外键与删除"，含 ADR-0003 D12。 */
@RunWith(RobolectricTestRunner::class)
class ForeignKeyTest : DbTest() {
    private val f = Fixtures

    @Test
    fun foreignKeysAreEnforced() {
        assertEquals(1L, queryLong("PRAGMA foreign_keys"))
    }

    @Test
    fun deletingCourseCascadesToEveryTable() = runTest {
        seedAll()
        exec("DELETE FROM course_space WHERE id = '${f.course.id}'")
        for (table in ALL_TABLES) assertEquals(table, 0L, count(table))
    }

    @Test
    fun deletingDocumentCascadesSegmentsAndNullsProvenance() = runTest {
        seedAll()
        exec("DELETE FROM document WHERE id = '${f.document.id}'")
        for (table in listOf("segment", "term_binding", "translation")) assertEquals(table, 0L, count(table))
        val kept = mapOf("term" to 1L, "sense" to 2L, "correction" to 1L, "mastery" to 1L, "provenance" to 1L)
        for ((table, rows) in kept) assertEquals(table, rows, count(table))
        assertNull(queryLong("SELECT docId FROM provenance"))
        assertNull(queryLong("SELECT segmentId FROM provenance"))
    }

    @Test
    fun deletingSegmentNullsOnlyProvenanceSegment() = runTest {
        seedAll()
        exec("DELETE FROM segment WHERE id = '${f.provenance.segmentId}'")
        assertNull(queryLong("SELECT segmentId FROM provenance"))
        assertEquals(1L, queryLong("SELECT COUNT(*) FROM provenance WHERE docId = '${f.document.id}'"))
        assertEquals(0L, queryLong("SELECT COUNT(*) FROM term_binding WHERE segmentId = '${f.binding.segmentId}'"))
        assertEquals(0L, count("translation"))
    }

    @Test
    fun deletingUnboundTermCascadesSensesMasteryProvenance() = runTest {
        seedAll()
        exec("DELETE FROM term_binding")
        exec("DELETE FROM term WHERE id = '${f.term.id}'")
        for (table in listOf("term", "sense", "mastery", "provenance")) assertEquals(table, 0L, count(table))
        assertEquals(1L, count("correction"))
    }

    @Test
    fun deletingTermWithBindingsIsRejected() = runTest {
        seedAll()
        assertConstraintFails { exec("DELETE FROM term WHERE id = '${f.term.id}'") }
        assertEquals(1L, count("term"))
        assertEquals(2L, count("sense"))
    }

    @Test
    fun deletingChosenSenseIsRejectedAtTheStatement() = runTest {
        seedAll()
        exec("DELETE FROM term_binding")
        var rejectedInside = false
        db.writeTransaction {
            assertConstraintFails { exec("DELETE FROM sense WHERE id = '${f.chosenSense.id}'") }
            rejectedInside = true
        }
        assertTrue(rejectedInside)
        assertEquals(2L, count("sense"))
    }

    @Test
    fun deletingBoundSenseIsRejectedWhenTheTransactionEnds() = runTest {
        seedAll()
        var statementRan = false
        assertConstraintFails {
            db.writeTransaction {
                exec("DELETE FROM sense WHERE id = '${f.otherSense.id}'")
                statementRan = true
            }
        }
        assertTrue(statementRan)
        assertEquals(2L, count("sense"))
        assertEquals(2L, count("term_binding"))
    }

    @Test
    fun databaseStaysUsableAfterARejectedWrite() = runTest {
        db.courseSpaceDao().insert(f.course.toEntity())
        assertConstraintFails { insertTerm(f.term.copy(chosenSenseId = "missing")) }
        insertTerm(f.term)
        assertEquals(f.term, db.termDao().getTerm(f.term.id))
        assertEquals(1L, count("term"))
    }

    /** writeTransaction 要提前检查的原因：COMMIT 因延迟外键失败后，事务仍然开着，数据还在连接上。 */
    @Test
    fun failedCommitLeavesTransactionOpen() {
        val conn = db.openHelper.writableDatabase
        exec("INSERT INTO course_space VALUES ('${f.course.id}', 'n', 'CS', NULL, '[]', 0, 0)")
        conn.beginTransaction()
        exec("INSERT INTO term VALUES ('t', '${f.course.id}', 'x', 'x', '[]', 'missing')")
        conn.setTransactionSuccessful()
        assertConstraintFails { conn.endTransaction() }
        // Android 已认为事务结束，但 SQLite 连接上的事务还开着：违规的行仍可见，再 BEGIN 会失败
        assertEquals(1L, count("term"))
        var stillOpen = false
        try {
            exec("BEGIN")
        } catch (expected: SQLiteException) {
            stillOpen = expected.message.orEmpty().contains("within a transaction")
        }
        assertTrue(stillOpen)
    }

    @Test
    fun deferredTableListMatchesSchema() {
        val deferred = mutableListOf<String>()
        db.openHelper.readableDatabase.query("SELECT name, sql FROM sqlite_master WHERE type = 'table'").use {
            while (it.moveToNext()) if (it.getString(1).orEmpty().contains("DEFERRABLE")) deferred += it.getString(0)
        }
        assertEquals(DEFERRED_FK_TABLES.sorted(), deferred.sorted())
    }

    @Test
    fun newTermAndSenseCommitTogether() = runTest {
        db.courseSpaceDao().insert(f.course.toEntity())
        insertTerm(f.term)
        assertEquals(f.term, db.termDao().getTerm(f.term.id))
    }

    @Test
    fun termWithDanglingChosenSenseFailsAtCommitAndLeavesNothing() = runTest {
        db.courseSpaceDao().insert(f.course.toEntity())
        val dangling = f.term.copy(chosenSenseId = "missing")
        assertConstraintFails { insertTerm(dangling) }
        assertEquals(0L, count("term"))
        assertEquals(0L, count("sense"))
    }

    @Test
    fun senseWithDanglingTermFailsAndLeavesNothing() = runTest {
        db.courseSpaceDao().insert(f.course.toEntity())
        assertConstraintFails {
            db.writeTransaction { db.termDao().insertSenses(listOf(f.chosenSense.toEntity("missing"))) }
        }
        assertEquals(0L, count("sense"))
        insertTerm(f.term)
        assertEquals(f.term, db.termDao().getTerm(f.term.id))
    }

    @Test
    fun bindingWithDanglingSenseFailsAndLeavesNothing() = runTest {
        seedAll()
        val dangling = f.binding.copy(start = 20, end = 25, senseId = "missing")
        assertConstraintFails { db.writeTransaction { db.termBindingDao().insertAll(listOf(dangling.toEntity())) } }
        assertEquals(2L, count("term_binding"))
    }

    @Test
    fun businessKeysAreUnique() = runTest {
        seedAll()
        val sameLemma = f.term.copy(
            id = "t-2",
            lemma = " BINARY\u00A0heap ",
            senses = listOf(f.chosenSense.copy(id = "s-9"))
        )
        assertConstraintFails { insertTerm(sameLemma.copy(chosenSenseId = "s-9")) }
        val sameSense =
            Sense("s-3", f.chosenSense.subjectTag, f.chosenSense.translation, "另一条释义", f.chosenSense.authority)
        assertConstraintFails { db.termDao().insertSenses(listOf(sameSense.toEntity(f.term.id))) }
        assertConstraintFails { db.documentDao().insert(f.document.copy(id = "d-2", title = "x").toEntity()) }
    }

    /** seq 本机单调递增、决定"最近一次"（data-model.md 第 1 节）：唯一索引保证最近一次不会并列。 */
    @Test
    fun correctionSeqIsUnique() = runTest {
        seedAll()
        val sameSeq = f.correction.copy(id = "r-2", seq = f.correction.seq)
        assertConstraintFails { db.correctionDao().insert(sameSeq.toEntity()) }
        db.correctionDao().insert(sameSeq.copy(seq = f.correction.seq + 1).toEntity())
        assertEquals(2L, count("correction"))
    }
}
