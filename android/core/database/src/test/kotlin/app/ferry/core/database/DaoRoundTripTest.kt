package app.ferry.core.database

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 写入数据库再读回来，经过真实的列类型（REAL、INTEGER、TEXT）后值不变。 */
@RunWith(RobolectricTestRunner::class)
class DaoRoundTripTest : DbTest() {
    @Test
    fun everyTableReadsBackWhatWasWritten() = runTest {
        seedAll()
        val f = Fixtures
        assertEquals(f.course, db.courseSpaceDao().get(f.course.id)?.toModel())
        assertEquals(f.document, db.documentDao().get(f.document.id)?.toModel())
        assertEquals(f.segments, db.segmentDao().getByDocument(f.document.id).map { it.toModel() })
        assertEquals(f.term, db.termDao().getTerm(f.term.id))
        assertEquals(
            listOf(f.binding),
            db.termBindingDao().getBySegment(f.binding.segmentId).map { it.toModel() }
        )
        assertEquals(
            f.translation,
            db.translationDao().get(f.translation.segmentId, f.translation.bindingFingerprint)?.toModel()
        )
        assertEquals(f.correction, db.correctionDao().get(f.correction.id)?.toModel())
        assertEquals(f.mastery, db.masteryDao().get(f.term.id)?.toModel())
        assertEquals(f.provenance, db.provenanceDao().get(f.provenance.id)?.toModel())
        assertEquals(f.readingDay, db.readingDayDao().get(f.course.id, f.readingDay.localDate)?.toModel())
    }

    @Test
    fun segmentsComeBackInReadingOrder() = runTest {
        seedAll()
        val shuffled = (10 downTo 6).map { Fixtures.segment(it, prefix = "b") }
        db.segmentDao().insertAll(shuffled.map { it.toEntity() })
        val orders = db.segmentDao().getByDocument(Fixtures.document.id).map { it.order }
        assertEquals(orders.sorted(), orders)
    }

    @Test
    fun missingRowsReadAsNull() = runTest {
        assertEquals(null, db.termDao().getTerm("nope"))
        assertEquals(null, db.documentDao().get("nope"))
    }
}
