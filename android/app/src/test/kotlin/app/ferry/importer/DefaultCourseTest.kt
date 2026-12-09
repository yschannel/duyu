package app.ferry.importer

import android.content.Context
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.model.Subject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 课程管理属于 T-16；T-15a 首次导入时建一门默认课程（本人 12/9 决定），只建一次。 */
@RunWith(RobolectricTestRunner::class)
class DefaultCourseTest {
    private lateinit var db: FerryDatabase
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("default-course-test", Context.MODE_PRIVATE)
    private var ids = 0

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(context, FerryDatabase::class.java).allowMainThreadQueries().build()
        prefs.edit().clear().commit()
    }

    @After
    fun closeDb() = db.close()

    private fun defaultCourse() =
        DefaultCourse(prefs, db.courseSpaceDao(), "数据结构", newId = { "course-${++ids}" }, now = { 42L })

    @Test
    fun firstCallCreatesTheCourse() = runTest {
        val course = defaultCourse().get()

        assertEquals("course-1", course.id)
        assertEquals("数据结构", course.name)
        assertEquals(Subject.CS, course.subject)
        assertEquals(42L, course.createdAt)
        assertNotNull(db.courseSpaceDao().get("course-1"))
    }

    @Test
    fun laterCallsAndNewInstancesReuseTheSameCourse() = runTest {
        val first = defaultCourse().get()
        val again = defaultCourse().get()

        assertEquals(first, again)
        assertEquals(1, ids)
    }

    @Test
    fun concurrentFirstCallsCreateOnlyOneCourse() = runTest {
        val shared = defaultCourse()
        val courses = List(5) { async { shared.get() } }.awaitAll()

        assertEquals(1, courses.map { it.id }.toSet().size)
        assertEquals(1, ids)
    }

    @Test
    fun rememberedIdWithoutRowIsRecreatedUnderTheSameId() = runTest {
        prefs.edit().putString(DefaultCourse.KEY_COURSE_ID, "kept-id").commit()

        val course = defaultCourse().get()

        assertEquals("kept-id", course.id)
        assertNotNull(db.courseSpaceDao().get("kept-id"))
        assertEquals(0, ids)
    }
}
