package app.ferry.term

import androidx.room.Room
import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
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
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 术语卡读的是本课程采用的义项（Term.chosenSenseId，data-model.md 第 2 节），只经公开写入路径造数据。 */
@RunWith(RobolectricTestRunner::class)
class DaoTermCardSourceTest {
    private lateinit var db: FerryDatabase
    private lateinit var source: DaoTermCardSource

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        source = DaoTermCardSource(db.termDao())
    }

    @After
    fun closeDb() = db.close()

    @Test
    fun chosenSenseIsShownNotTheFirstOne() = runTest {
        db.courseSpaceDao().insert(CourseSpace("c", "DS", Subject.CS, null, emptyList(), 0L, 0L).toEntity())
        ImportWriter(db).importDocument(
            Document("d", "c", "ch1", DocSource.PDF_TEXT, "hash", 1, 1, 0L),
            listOf(Segment("s", "d", 0, "p0", SegmentRole.BODY, "heaps are trees", 1, null, null))
        )
        val term = ExtractedTerm(
            lemma = "heap",
            occurrences = listOf(TermOccurrence("s", 0, 5, "heaps")),
            senses = listOf(
                ExtractedSense("general", "一堆", "日常义", Authority.MODEL),
                ExtractedSense("ds", "堆", "满足堆性质的完全二叉树", Authority.STANDARD)
            ),
            chosenSenseIndex = 1,
            confidence = 0.9f
        )
        ExtractionWriter(db).submit(TermExtractionBatch("c", listOf("s"), listOf(term)))
        val termId = db.termBindingDao().getBySegment("s").single().termId

        val sense = source.term(termId)
        assertEquals(TermSense(termId, "heap", "堆", "满足堆性质的完全二叉树", Authority.STANDARD), sense)
    }

    @Test
    fun unknownTermIsNull() = runTest {
        assertNull(source.term("nope"))
    }
}
