package app.ferry.core.database

import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 课程主页的文档列表（T-16a，本人 12/13 同意新增的只读查询）：只列本课的，按导入时间倒序。 */
@RunWith(RobolectricTestRunner::class)
class DocumentByCourseTest : DbTest() {
    private val f = Fixtures

    private suspend fun seedCourses() {
        db.courseSpaceDao().insert(f.course.toEntity())
        db.courseSpaceDao().insert(f.otherCourse.toEntity())
    }

    private fun doc(n: Int, courseId: String = f.course.id, importedAt: Long) = f.document.copy(
        id = "d0000000-0000-4000-8000-00000000000$n",
        courseId = courseId,
        title = "Doc $n",
        contentHash = n.toString().repeat(64),
        importedAt = importedAt
    )

    @Test
    fun listsOnlyThisCourseNewestFirst() = runTest {
        seedCourses()
        val older = doc(1, importedAt = f.T0)
        val newer = doc(2, importedAt = f.T0 + 5)
        val elsewhere = doc(3, courseId = f.otherCourse.id, importedAt = f.T0 + 9)
        listOf(older, elsewhere, newer).forEach { db.documentDao().insert(it.toEntity()) }

        val listed = db.documentDao().getByCourse(f.course.id).map { it.toModel() }

        assertEquals(listOf(newer, older), listed)
    }

    @Test
    fun sameImportTimeIsOrderedById() = runTest {
        seedCourses()
        val b = doc(2, importedAt = f.T0)
        val a = doc(1, importedAt = f.T0)
        listOf(b, a).forEach { db.documentDao().insert(it.toEntity()) }

        assertEquals(listOf(a.id, b.id), db.documentDao().getByCourse(f.course.id).map { it.id })
    }

    @Test
    fun courseWithoutDocumentsOrUnknownCourseGivesEmptyList() = runTest {
        seedCourses()

        assertEquals(emptyList<Any>(), db.documentDao().getByCourse(f.course.id))
        assertEquals(emptyList<Any>(), db.documentDao().getByCourse("nope"))
    }
}
