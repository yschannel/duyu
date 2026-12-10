package app.ferry.importer

import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.domain.pdf.PARSER_VERSION
import app.ferry.core.domain.pdf.UnsupportedReason
import app.ferry.core.domain.pdf.sha256Hex
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Subject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** data-model.md 第 6 节第 1 步：解析后一个事务写入文档和全部段落；同一文件导入同一门课两次不重复入库。 */
@RunWith(RobolectricTestRunner::class)
class DocumentImporterTest {
    private lateinit var db: FerryDatabase
    private lateinit var importer: DocumentImporter
    private var ids = 0

    // 先建 PdfTextExtractor（它初始化 PDFBox 的资源），再生成测试 PDF，所以用 lazy
    private val pdf by lazy {
        TestPdfs.textPdf(
            listOf(
                listOf(
                    PdfLine("Heaps", 72f, 700f, size = 16f, bold = true),
                    PdfLine("A binary heap is a complete binary tree that satisfies the heap order.", 72f, 660f),
                    PdfLine("Each node stores a key that is no smaller than the key of its parent.", 72f, 646f),
                    PdfLine("Insertion places the new key at the last position and sifts it up.", 72f, 610f),
                    PdfLine("Removal swaps the root with the last key and sifts it down again.", 72f, 596f)
                )
            )
        )
    }

    @Before
    fun openDb() = runTest {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        for (id in listOf("c1", "c2")) {
            db.courseSpaceDao().insert(CourseSpace(id, "数据结构", Subject.CS, null, emptyList(), 0, 0L).toEntity())
        }
        importer = DocumentImporter(
            ImportWriter(db),
            PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication())),
            newId = { "doc-${++ids}" },
            now = { 1_000L },
            parseDispatcher = Dispatchers.Unconfined
        )
    }

    @After
    fun closeDb() = db.close()

    @Test
    fun importWritesDocumentAndUnextractedSegments() = runTest {
        val outcome = importer.import(pdf, "heaps.pdf", "c1")

        assertEquals(ImportOutcome.Opened("doc-1", created = true), outcome)
        val doc = checkNotNull(db.documentDao().get("doc-1"))
        assertEquals("c1", doc.courseId)
        assertEquals("heaps", doc.title)
        assertEquals(sha256Hex(pdf), doc.contentHash)
        assertEquals(PARSER_VERSION, doc.parserVersion)
        assertEquals(DocSource.PDF_TEXT.name, doc.source)
        assertEquals(1, doc.pageCount)
        assertEquals(1_000L, doc.importedAt)
        val segments = db.segmentDao().getByDocument("doc-1")
        assertTrue(segments.isNotEmpty())
        assertTrue(segments.all { it.termsExtractedAt == null && it.docId == "doc-1" })
    }

    @Test
    fun sameFileIntoSameCourseTwiceOpensTheExistingDocument() = runTest {
        importer.import(pdf, "heaps.pdf", "c1")
        val segmentsBefore = db.segmentDao().getByDocument("doc-1")

        val second = importer.import(pdf, "renamed.pdf", "c1")

        assertEquals(ImportOutcome.Opened("doc-1", created = false), second)
        assertEquals(segmentsBefore, db.segmentDao().getByDocument("doc-1"))
        assertEquals(null, db.documentDao().get("doc-2"))
        assertEquals("heaps", db.documentDao().get("doc-1")?.title)
    }

    /**
     * 同一文件同时导入同一门课两次（T-15c）：两边都在查重时没找到、都去解析，后提交的一次在事务里撞上业务唯一键。
     * 只入库一份，两边打开同一个文档，后到的一方不报错。
     */
    @Test
    fun concurrentImportsOfTheSameFileStoreOneCopyAndBothOpenIt() = runTest {
        // newId 在查重没找到之后才调用：两边都走到这里再放行，保证两边都去解析、都去写
        val bothMissed = CountDownLatch(2)
        val racing = DocumentImporter(
            ImportWriter(db),
            PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication())),
            newId = {
                val id = synchronized(this@DocumentImporterTest) { "doc-${++ids}" }
                bothMissed.countDown()
                check(bothMissed.await(WAIT_SECONDS, TimeUnit.SECONDS)) { "另一次导入没有走到解析" }
                id
            },
            now = { 1_000L },
            parseDispatcher = Dispatchers.IO
        )
        val outcomes = List(2) { async(Dispatchers.IO) { racing.import(pdf, "heaps.pdf", "c1") } }.awaitAll()

        val opened = outcomes.map { it as ImportOutcome.Opened }
        assertEquals("两边应打开同一个文档", 1, opened.map { it.docId }.toSet().size)
        assertEquals(listOf(false, true), opened.map { it.created }.sorted())
        val winner = opened.single { it.created }.docId
        val loser = setOf("doc-1", "doc-2").single { it != winner }
        assertEquals(null, db.documentDao().get(loser))
        assertTrue(db.segmentDao().getByDocument(loser).isEmpty())
        assertTrue(db.segmentDao().getByDocument(winner).isNotEmpty())
    }

    @Test
    fun sameFileIntoAnotherCourseIsASeparateDocument() = runTest {
        importer.import(pdf, "heaps.pdf", "c1")
        val other = importer.import(pdf, "heaps.pdf", "c2")

        assertEquals(ImportOutcome.Opened("doc-2", created = true), other)
        val ids1 = db.segmentDao().getByDocument("doc-1").map { it.id }
        val ids2 = db.segmentDao().getByDocument("doc-2").map { it.id }
        assertEquals(ids1.size, ids2.size)
        assertTrue(ids1.intersect(ids2.toSet()).isEmpty())
    }

    @Test
    fun unsupportedFilesWriteNothing() = runTest {
        val cases = mapOf(
            TestPdfs.imageOnlyPdf(1) to UnsupportedReason.SCANNED,
            "not a pdf".toByteArray() to UnsupportedReason.UNREADABLE
        )
        for ((bytes, reason) in cases) {
            assertEquals(ImportOutcome.Unsupported(reason), importer.import(bytes, "x.pdf", "c1"))
        }
        assertEquals(null, db.documentDao().get("doc-1"))
        assertEquals(null, db.documentDao().get("doc-2"))
    }

    @Test
    fun titleDropsPdfExtensionOnly() {
        val cases = mapOf(
            "Chapter 6.pdf" to "Chapter 6",
            "notes.PDF" to "notes",
            "a.b.pdf" to "a.b",
            "no-extension" to "no-extension",
            ".pdf" to ".pdf",
            "  spaced.pdf  " to "spaced"
        )
        for ((name, title) in cases) assertEquals(name, title, documentTitle(name))
        assertNotEquals("", documentTitle(""))
    }

    private companion object {
        const val WAIT_SECONDS = 10L
    }
}
