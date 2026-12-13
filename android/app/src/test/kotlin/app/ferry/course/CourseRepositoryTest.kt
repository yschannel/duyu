package app.ferry.course

import android.content.Context
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.Subject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 当前课程：新建后记住 id；T-15a 默认课程记住的 id 直接接管；文档按导入时间倒序列出。 */
@RunWith(RobolectricTestRunner::class)
class CourseRepositoryTest {
    private lateinit var db: FerryDatabase
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(CourseRepository.PREFS_NAME, Context.MODE_PRIVATE)
    private var ids = 0

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(context, FerryDatabase::class.java).allowMainThreadQueries().build()
        prefs.edit().clear().commit()
    }

    @After
    fun closeDb() = db.close()

    private fun repository() = CourseRepository(
        prefs = prefs,
        courses = db.courseSpaceDao(),
        documents = db.documentDao(),
        newId = { "course-${++ids}" },
        now = { 42L }
    )

    private fun document(id: String, courseId: String, importedAt: Long, title: String = id) = Document(
        id = id,
        courseId = courseId,
        title = title,
        source = DocSource.PDF_TEXT,
        contentHash = id.padEnd(64, '0'),
        parserVersion = 1,
        pageCount = 7,
        importedAt = importedAt
    )

    @Test
    fun noCourseBeforeAnyIsCreated() = runTest {
        assertNull(repository().current())
    }

    @Test
    fun createdCourseIsStoredAndBecomesCurrent() = runTest {
        val created = repository().create("数据结构", Subject.OTHER)

        assertEquals(
            CourseSpace("course-1", "数据结构", Subject.OTHER, null, emptyList(), 0, createdAt = 42L),
            created
        )
        assertNotNull(db.courseSpaceDao().get("course-1"))
        // 新实例（如进程重启后）仍找回同一门课
        assertEquals(created, repository().current())
    }

    @Test
    fun defaultCourseRememberedByT15aIsTakenOver() = runTest {
        val legacy = CourseSpace("legacy", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        db.courseSpaceDao().insert(legacy.toEntity())
        db.documentDao().insert(document("d-old", "legacy", importedAt = 5L).toEntity())
        prefs.edit().putString(CourseRepository.KEY_COURSE_ID, "legacy").commit()

        val repo = repository()

        assertEquals(legacy, repo.current())
        assertEquals(listOf("d-old"), repo.documents("legacy").map { it.id })
        assertEquals(0, ids)
    }

    @Test
    fun rememberedIdWithoutRowMeansNoCourseAndIsForgotten() = runTest {
        prefs.edit().putString(CourseRepository.KEY_COURSE_ID, "gone").commit()

        assertNull(repository().current())
        assertNull(prefs.getString(CourseRepository.KEY_COURSE_ID, null))
        assertNull(db.courseSpaceDao().get("gone"))
    }

    @Test
    fun documentsOfTheCourseNewestFirst() = runTest {
        val repo = repository()
        val course = repo.create("数据结构", Subject.CS)
        val other = repo.create("操作系统", Subject.CS)
        db.documentDao().insert(document("d-1", course.id, importedAt = 10L, title = "Heaps").toEntity())
        db.documentDao().insert(document("d-2", course.id, importedAt = 20L, title = "Trees").toEntity())
        db.documentDao().insert(document("d-3", other.id, importedAt = 30L).toEntity())

        assertEquals(
            listOf(CourseDocument("d-2", "Trees", pageCount = 7), CourseDocument("d-1", "Heaps", pageCount = 7)),
            repo.documents(course.id)
        )
    }
}
