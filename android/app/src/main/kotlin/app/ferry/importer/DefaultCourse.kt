package app.ferry.importer

import android.content.SharedPreferences
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 导入用的默认课程（本人 12/9 决定，T-16 做新建课程时替换）：第一次用时生成 id 记进 [prefs]、写入课程表，之后都用它。
 * CourseSpace 没有业务唯一键、CourseSpaceDao 也没有"列出课程"的查询（加查询要改契约），所以靠记住的 id 找回。
 * 记住的 id 在、但库里没有这一行（如清过数据库）时，按同一个 id 重建。
 */
class DefaultCourse(
    private val prefs: SharedPreferences,
    private val courses: CourseSpaceDao,
    private val name: String,
    private val newId: () -> String,
    private val now: () -> Long
) {
    private val mutex = Mutex()

    suspend fun get(): CourseSpace = mutex.withLock {
        val id = prefs.getString(KEY_COURSE_ID, null)
            ?: newId().also { prefs.edit().putString(KEY_COURSE_ID, it).apply() }
        courses.get(id)?.toModel() ?: create(id)
    }

    private suspend fun create(id: String): CourseSpace {
        val course = CourseSpace(
            id = id,
            name = name,
            subject = Subject.CS,
            textbook = null,
            syllabusKeywords = emptyList(),
            glossaryVersion = 0,
            createdAt = now()
        )
        courses.insert(course.toEntity())
        return course
    }

    companion object {
        const val PREFS_NAME = "ferry_default_course"
        const val KEY_COURSE_ID = "course_id"
    }
}
