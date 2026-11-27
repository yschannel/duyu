package app.ferry.core.model

// 领域模型，字段与 docs/api/data-model.md 第 2 节一一对应；不带任何 Room 注解（第 6 节）

/** 课程空间。 */
data class CourseSpace(
    val id: String,
    val name: String,
    val subject: Subject,
    val textbook: String?,
    val syllabusKeywords: List<String>,
    val glossaryVersion: Long,
    val createdAt: Long
)

enum class Subject { CS, OTHER }

/** 阅读日：身份 = (courseId, localDate)，localDate 按阅读发生时的设备时区算好（ADR-0003 D7）。 */
data class ReadingDay(val courseId: String, val localDate: String, val dwellMs: Long)
