package app.ferry.importer

import android.content.Context
import android.net.Uri
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 读选中的文件：超过大小上限不读完、读不出时不抛异常，成功时导入指定的课程。 */
@RunWith(RobolectricTestRunner::class)
class ContentPdfImportTest {
    private lateinit var db: FerryDatabase
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var ids = 0

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(context, FerryDatabase::class.java).allowMainThreadQueries().build()
        runBlocking {
            db.courseSpaceDao().insert(
                CourseSpace("c-1", "数据结构", Subject.CS, null, emptyList(), 0, 0L).toEntity()
            )
        }
    }

    @After
    fun closeDb() = db.close()

    private fun import(maxBytes: Int = ContentPdfImport.MAX_BYTES): ContentPdfImport {
        val importer = DocumentImporter(
            ImportWriter(db),
            PdfImporter(PdfTextExtractor(context)),
            newId = { "d-${++ids}" },
            now = { 0L },
            parseDispatcher = Dispatchers.Unconfined
        )
        return ContentPdfImport(context.contentResolver, importer, Dispatchers.Unconfined, maxBytes)
    }

    private fun file(bytes: ByteArray): String {
        val f = File(context.cacheDir, "chapter.pdf").apply { writeBytes(bytes) }
        return Uri.fromFile(f).toString()
    }

    @Test
    fun readableFileIsImportedIntoTheGivenCourse() = runTest {
        val sut = import()
        val uri = file(TestPdfs.textPdf(listOf(TestPdfs.samplePage("1 Arrays"))))

        val outcome = sut.import(uri, "c-1")

        assertTrue(outcome.toString(), outcome is ImportOutcome.Opened)
        val doc = checkNotNull(db.documentDao().get((outcome as ImportOutcome.Opened).docId))
        assertEquals("c-1", doc.courseId)
        assertTrue(db.segmentDao().getByDocument(doc.id).isNotEmpty())
    }

    @Test
    fun fileOverTheLimitIsNotImported() = runTest {
        val outcome = import(maxBytes = 10).import(file(ByteArray(11)), "c-1")

        assertEquals(ImportOutcome.TooLarge, outcome)
        assertEquals(emptyList<Any>(), db.documentDao().getByCourse("c-1"))
    }

    @Test
    fun fileExactlyAtTheLimitIsRead() = runTest {
        // 10 个字节不是 PDF：读完了、交给解析器，解析器判为损坏
        val outcome = import(maxBytes = 10).import(file(ByteArray(10)), "c-1")

        assertTrue(outcome.toString(), outcome is ImportOutcome.Unsupported)
    }

    @Test
    fun missingFileIsAReadFailure() = runTest {
        val missing = Uri.fromFile(File(context.cacheDir, "gone.pdf")).toString()

        assertEquals(ImportOutcome.ReadFailed, import().import(missing, "c-1"))
    }
}
