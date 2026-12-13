package app.ferry.course

import android.content.Context
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.Subject
import kotlinx.coroutines.Dispatchers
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

    private val flaky by lazy { FlakyPrefs(prefs) }

    private fun repository(newId: () -> String = { "course-${++ids}" }) = CourseRepository(
        prefs = flaky,
        courses = db.courseSpaceDao(),
        documents = db.documentDao(),
        newId = newId,
        now = { 42L },
        io = Dispatchers.Unconfined
    )

    private fun courseCount(): Long = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM course_space").use {
        it.moveToFirst()
        it.getLong(0)
    }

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
    fun idIsCommittedSynchronouslyBeforeReportingSuccess() = runTest {
        val created = repository().create("数据结构", Subject.CS)

        assertNotNull(created)
        assertEquals(1, flaky.commits)
    }

    @Test
    fun failedCommitReportsFailureAndLeavesNothingBehind() = runTest {
        // P1-1：内存已改、写盘失败。不能报告成功，也不能留下一门界面找不到的课
        flaky.failCommits = true
        val repo = repository()

        assertNull(repo.create("数据结构", Subject.CS))

        assertEquals(0L, courseCount())
        assertNull(prefs.getString(CourseRepository.KEY_COURSE_ID, null))
        assertNull(repo.current())
    }

    @Test
    fun failedCommitKeepsThePreviousCourse() = runTest {
        val repo = repository()
        val previous = checkNotNull(repo.create("数据结构", Subject.CS))
        flaky.failCommits = true

        assertNull(repo.create("操作系统", Subject.OTHER))

        assertEquals(previous, repo.current())
        assertEquals(1L, courseCount())
    }

    @Test
    fun failedInsertRestoresThePreviousId() = runTest {
        val repo = repository(newId = { "legacy" })
        val legacy = CourseSpace("legacy", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        db.courseSpaceDao().insert(legacy.toEntity())
        prefs.edit().putString(CourseRepository.KEY_COURSE_ID, "legacy").commit()

        // 新 id 撞上已有主键：插入失败
        assertNull(repo.create("操作系统", Subject.OTHER))

        assertEquals(legacy, repo.current())
        assertEquals(1L, courseCount())
    }

    @Test
    fun killedAfterIdCommittedBeforeInsertComesBackToNewCourse() = runTest {
        // id 先落盘、课程还没写入时进程被杀：下次启动是"有 id、没有行"，忘掉 id，回到新建课程页
        prefs.edit().putString(CourseRepository.KEY_COURSE_ID, "course-1").commit()

        assertNull(repository().current())
        assertNull(prefs.getString(CourseRepository.KEY_COURSE_ID, null))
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
        val course = checkNotNull(repo.create("数据结构", Subject.CS))
        val other = checkNotNull(repo.create("操作系统", Subject.CS))
        db.documentDao().insert(document("d-1", course.id, importedAt = 10L, title = "Heaps").toEntity())
        db.documentDao().insert(document("d-2", course.id, importedAt = 20L, title = "Trees").toEntity())
        db.documentDao().insert(document("d-3", other.id, importedAt = 30L).toEntity())

        assertEquals(
            listOf(CourseDocument("d-2", "Trees", pageCount = 7), CourseDocument("d-1", "Heaps", pageCount = 7)),
            repo.documents(course.id)
        )
    }
}
