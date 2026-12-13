package app.ferry.course

import android.content.SharedPreferences
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 当前课程（T-16a）：新建课程后把 id 记进 [prefs]，之后启动都打开这门课。没有"列出课程"的查询
 * （本人 12/13 只同意新增 DocumentDao.getByCourse），所以和 T-15a 的默认课程一样靠记住的 id 找回。
 *
 * prefs 文件名和键沿用 T-15a 的 DefaultCourse：已经导入过文档的安装，默认课程"数据结构"直接成为当前课程，
 * 文档不丢。记住的 id 在、库里却没有这一行（如清过数据库）时，忘掉这个 id，让用户重新新建。
 */
class CourseRepository(
    private val prefs: SharedPreferences,
    private val courses: CourseSpaceDao,
    private val documents: DocumentDao,
    private val newId: () -> String,
    private val now: () -> Long
) : CourseHomeSource,
    CreateCourse {
    private val mutex = Mutex()

    override suspend fun current(): CourseSpace? = mutex.withLock {
        val id = prefs.getString(KEY_COURSE_ID, null) ?: return null
        courses.get(id)?.toModel() ?: run {
            prefs.edit().remove(KEY_COURSE_ID).apply()
            null
        }
    }

    override suspend fun create(name: String, subject: Subject): CourseSpace = mutex.withLock {
        val course = CourseSpace(
            id = newId(),
            name = name,
            subject = subject,
            textbook = null,
            syllabusKeywords = emptyList(),
            glossaryVersion = 0,
            createdAt = now()
        )
        courses.insert(course.toEntity())
        // 先入库再记 id：中途被杀时最多留下一门没被记住的课，不会记住一个库里没有的 id
        prefs.edit().putString(KEY_COURSE_ID, course.id).apply()
        course
    }

    override suspend fun documents(courseId: String): List<CourseDocument> =
        documents.getByCourse(courseId).map { CourseDocument(it.id, it.title, it.pageCount) }

    companion object {
        /** 与 T-15a 的 DefaultCourse 相同，升级后接管默认课程。 */
        const val PREFS_NAME = "ferry_default_course"
        const val KEY_COURSE_ID = "course_id"
    }
}
