package app.ferry.course

import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject

/**
 * 新建一门课程并记为当前课程；生产实现见 [CourseRepository]。[name] 已去掉首尾空白、不为空。
 * 返回 null 表示没保存成功（当前课程 id 没能落盘或写库失败），这时什么都没留下，可以重试。
 */
fun interface CreateCourse {
    suspend fun create(name: String, subject: Subject): CourseSpace?
}

/** 课程主页的数据来源；UI 层不直接碰 Room（android/AGENTS.md）。 */
interface CourseHomeSource {
    /** 当前课程；还没有建过课程时为 null。 */
    suspend fun current(): CourseSpace?

    /** 本课的文档，最近导入的在前。 */
    suspend fun documents(courseId: String): List<CourseDocument>
}

/** 课程主页列表里的一份文档。 */
data class CourseDocument(val id: String, val title: String, val pageCount: Int) {
    // 标题来自用户的文件名，日志里只给长度
    override fun toString(): String = "CourseDocument(id=$id, title=<${title.length} chars>, pageCount=$pageCount)"
}

/** 课程名去掉首尾空白（含全角空格）后不能为空；返回 null 表示不合法。 */
internal fun normalizeCourseName(raw: String): String? = raw.trim { it.isWhitespace() }.ifEmpty { null }

/** [SAVE_FAILED]：保存没成功（见 [CreateCourse]），再点保存重试。 */
enum class NewCourseError { NAME_BLANK, SUBJECT_MISSING, SAVE_FAILED }

/** 新建课程表单。[createdCourseId] 非空时宿主进入课程主页，然后发 [NewCourseIntent.Navigated]。 */
data class NewCourseState(
    val name: String = "",
    val subject: Subject? = null,
    val errors: Set<NewCourseError> = emptySet(),
    val saving: Boolean = false,
    val createdCourseId: String? = null
) {
    override fun toString(): String = "NewCourseState(name=<${name.length} chars>, subject=$subject, " +
        "errors=$errors, saving=$saving, createdCourseId=$createdCourseId)"
}

sealed interface NewCourseIntent {
    data class NameChanged(val name: String) : NewCourseIntent {
        override fun toString(): String = "NameChanged(<${name.length} chars>)"
    }

    data class SubjectChosen(val subject: Subject) : NewCourseIntent

    data object Save : NewCourseIntent

    data object Navigated : NewCourseIntent
}

sealed interface CourseHomeState {
    data object Loading : CourseHomeState

    /** 还没有当前课程：宿主显示新建课程页。 */
    data object NoCourse : CourseHomeState

    data class Ready(
        val courseId: String,
        val name: String,
        val subject: Subject,
        val documents: List<CourseDocument>
    ) : CourseHomeState {
        override fun toString(): String =
            "Ready(courseId=$courseId, name=<${name.length} chars>, subject=$subject, documents=$documents)"
    }
}

sealed interface CourseHomeIntent {
    /** 重新读当前课程和文档列表（新建课程后、从阅读页回到前台时）。 */
    data object Refresh : CourseHomeIntent

    /** 系统文件选择器返回了文件；主页还没 Ready 时先暂存，Ready 后再发出 [ImportRequest]。 */
    data class PdfPicked(val uri: String) : CourseHomeIntent {
        override fun toString(): String = "PdfPicked(uri=<${uri.length} chars>)"
    }

    /** 宿主已把 [ImportRequest] 交给导入，清掉暂存。 */
    data object ImportStarted : CourseHomeIntent
}

/** 把 [uri] 导入课程 [courseId]。content:// 地址可能带文件名，日志里只给长度。 */
data class ImportRequest(val uri: String, val courseId: String) {
    override fun toString(): String = "ImportRequest(uri=<${uri.length} chars>, courseId=$courseId)"
}

/** 测试与 UI 自动化用的节点标签。 */
object CourseTags {
    const val NAME_FIELD = "course_name"
    const val SUBJECT_CS = "course_subject_cs"
    const val SUBJECT_OTHER = "course_subject_other"
    const val SAVE = "course_save"
    const val IMPORT = "course_import_pdf"
    const val DOCUMENT_PREFIX = "course_document_"
}
