package app.ferry.course

import android.content.SharedPreferences
import android.database.SQLException
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 当前课程（T-16a）：新建课程后把 id 记进 [prefs]，之后启动都打开这门课。没有"列出课程"的查询
 * （本人 12/13 只同意新增 DocumentDao.getByCourse），所以和 T-15a 的默认课程一样靠记住的 id 找回。
 *
 * prefs 文件名和键沿用 T-15a 的 DefaultCourse：已经导入过文档的安装，默认课程"数据结构"直接成为当前课程，
 * 文档不丢。记住的 id 在、库里却没有这一行（如清过数据库）时，忘掉这个 id，让用户重新新建。
 *
 * 新建时先把 id 同步写盘（commit，在 [io] 上），确认成功后才写课程（Codex 第 1 轮 P1-1）：没有课程列表，
 * 一门没被记住的课在界面上永远找不到，所以不能用 apply()（只改内存、写盘失败不报告）。两步之间进程被杀时，
 * 下次启动是"有 id、没有行"，按上面的规则回到新建课程页，什么都没丢。
 */
class CourseRepository(
    private val prefs: SharedPreferences,
    private val courses: CourseSpaceDao,
    private val documents: DocumentDao,
    private val newId: () -> String,
    private val now: () -> Long,
    private val io: CoroutineDispatcher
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

    override suspend fun create(name: String, subject: Subject): CourseSpace? = mutex.withLock {
        val previous = prefs.getString(KEY_COURSE_ID, null)
        val course = CourseSpace(
            id = newId(),
            name = name,
            subject = subject,
            textbook = null,
            syllabusKeywords = emptyList(),
            glossaryVersion = 0,
            createdAt = now()
        )
        if (!remember(course.id)) {
            // commit 写盘失败时内存里已经是新 id，改回去，免得之后的 current() 以为保存成功了
            remember(previous)
            return@withLock null
        }
        try {
            courses.insert(course.toEntity())
        } catch (@Suppress("SwallowedException") e: SQLException) {
            // 异常消息可能带课程名，不往外传；只报"没保存成功"
            remember(previous)
            return@withLock null
        }
        course
    }

    /** 同步写盘；返回是否落盘成功。[id] 为 null 时删掉记录。 */
    private suspend fun remember(id: String?): Boolean = withContext(io) {
        val editor = prefs.edit()
        if (id == null) editor.remove(KEY_COURSE_ID) else editor.putString(KEY_COURSE_ID, id)
        editor.commit()
    }

    override suspend fun documents(courseId: String): List<CourseDocument> =
        documents.getByCourse(courseId).map { CourseDocument(it.id, it.title, it.pageCount) }

    companion object {
        /** 与 T-15a 的 DefaultCourse 相同，升级后接管默认课程。 */
        const val PREFS_NAME = "ferry_default_course"
        const val KEY_COURSE_ID = "course_id"
    }
}
