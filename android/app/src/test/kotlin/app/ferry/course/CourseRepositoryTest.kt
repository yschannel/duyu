package app.ferry.course

import android.content.Context
import android.database.SQLException
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.entity.CourseSpaceEntity
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.Subject
import app.ferry.di.CourseModule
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
    private var ids = 0

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(context, FerryDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun closeDb() = db.close()

    private var flaky = FlakyPrefs()

    /** 磁盘上已经记着 [id]（如上一次运行留下的）。 */
    private fun remembered(id: String) {
        flaky = FlakyPrefs(mapOf(CourseRepository.KEY_COURSE_ID to id))
    }

    private fun repository(newId: () -> String = { "course-${++ids}" }, prefs: FlakyPrefs = flaky) = CourseRepository(
        prefs = prefs,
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
        assertNull(flaky.getString(CourseRepository.KEY_COURSE_ID, null))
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
        // 当前课是 A；新 id 撞上已有的课 B，插入失败。还原必须回到 A（新旧 id 不同，删掉还原这一步就会停在 B）
        val a = CourseSpace("A", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        val b = CourseSpace("B", "编译原理", Subject.CS, null, emptyList(), 0, createdAt = 2L)
        db.courseSpaceDao().insert(a.toEntity())
        db.courseSpaceDao().insert(b.toEntity())
        remembered("A")
        val repo = repository(newId = { "B" })

        assertNull(repo.create("操作系统", Subject.OTHER))

        assertEquals(a, repo.current())
        assertEquals("A", flaky.disk[CourseRepository.KEY_COURSE_ID])
        assertEquals(2L, courseCount())
    }

    @Test
    fun firstCommitFailingLeavesDiskUntouchedAcrossRestart() = runTest {
        val a = CourseSpace("A", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        db.courseSpaceDao().insert(a.toEntity())
        remembered("A")
        // 记新 id 的第 1 次 commit 失败，改回 A 的第 2 次也失败：内存先后变成新 id、A，磁盘始终是 A
        flaky.failOn += setOf(1, 2)

        assertNull(repository().create("操作系统", Subject.OTHER))

        assertEquals(a, repository(prefs = flaky.restart()).current())
        assertEquals(1L, courseCount())
    }

    @Test
    fun restoreFailingAfterInsertFailureFallsBackToNewCourseAfterRestart() = runTest {
        // 已知限制（开放多课程时重新核对）：新 id 已落盘、插入失败、改回 A 的 commit 也失败。
        // 本次运行内存里是 A，照常显示；重启后磁盘上是没有行的新 id，按"有 id 没有行"忘掉它、回到新建课程页。
        // A 的课程仍在库里，没有被删
        val a = CourseSpace("A", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        db.courseSpaceDao().insert(a.toEntity())
        remembered("A")
        flaky.failOn += 2
        val failingInsert = object : CourseSpaceDao by db.courseSpaceDao() {
            override suspend fun insert(course: CourseSpaceEntity) = throw SQLException("disk full")
        }
        val repo = CourseRepository(flaky, failingInsert, db.documentDao(), { "new" }, { 42L }, Dispatchers.Unconfined)

        assertNull(repo.create("操作系统", Subject.OTHER))
        assertEquals(a, repo.current())
        assertEquals("new", flaky.disk[CourseRepository.KEY_COURSE_ID])

        val restarted = flaky.restart()
        assertNull(repository(prefs = restarted).current())
        assertNull(restarted.disk[CourseRepository.KEY_COURSE_ID])
        assertNotNull(db.courseSpaceDao().get("A"))
    }

    @Test
    fun killedAfterIdCommittedBeforeInsertComesBackToNewCourse() = runTest {
        // id 先落盘、课程还没写入时进程被杀：下次启动是"有 id、没有行"，忘掉 id，回到新建课程页
        remembered("course-1")

        assertNull(repository().current())
        assertNull(flaky.getString(CourseRepository.KEY_COURSE_ID, null))
    }

    @Test
    fun defaultCourseRememberedByT15aIsTakenOver() = runTest {
        val legacy = CourseSpace("legacy", "数据结构", Subject.CS, null, emptyList(), 0, createdAt = 1L)
        db.courseSpaceDao().insert(legacy.toEntity())
        db.documentDao().insert(document("d-old", "legacy", importedAt = 5L).toEntity())
        // T-15a 的 DefaultCourse 写下的文件名和键，用字面量固定：改了 PREFS_NAME / KEY_COURSE_ID 这条就失败
        context.getSharedPreferences("ferry_default_course", Context.MODE_PRIVATE)
            .edit().clear().putString("course_id", "legacy").commit()

        // 走生产的装配（CourseModule），不经测试替身
        val repo = CourseModule.courseRepository(context, db)

        assertEquals(legacy, repo.current())
        assertEquals(listOf("d-old"), repo.documents("legacy").map { it.id })
        assertEquals(1L, courseCount())
    }

    @Test
    fun rememberedIdWithoutRowMeansNoCourseAndIsForgotten() = runTest {
        remembered("gone")

        assertNull(repository().current())
        assertNull(flaky.getString(CourseRepository.KEY_COURSE_ID, null))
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
