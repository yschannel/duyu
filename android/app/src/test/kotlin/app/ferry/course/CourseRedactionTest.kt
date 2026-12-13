package app.ferry.course

import app.ferry.core.model.Subject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 课程包里持有课程名、文档标题的四个类型，toString 不带出这些内容（AGENTS.md 第 5 节）。
 * 等长哨兵：把私密字段换成等长的另一串，toString 必须完全不变；短值、只打印一部分也能查出。
 */
class CourseRedactionTest {
    private fun cases(name: String, title: String): List<Any> = listOf(
        CourseDocument("d-1", title, 12),
        NewCourseState(name = name, subject = Subject.CS, errors = setOf(NewCourseError.SAVE_FAILED)),
        NewCourseIntent.NameChanged(name),
        CourseHomeState.Ready("c-1", name, Subject.OTHER, listOf(CourseDocument("d-2", title, 3)))
    )

    @Test
    fun equalLengthSentinelsLeaveEveryToStringUnchanged() {
        val pairs = listOf("a" to "b", "数据结构" to "操作系统", "Heaps & Trees" to "XXXXXXXXXXXXX")
        for ((x, y) in pairs) {
            val a = cases(name = x, title = y).map(Any::toString)
            val b = cases(name = y, title = x).map(Any::toString)
            assertEquals("$x / $y", a, b)
        }
    }

    @Test
    fun idsAndSubjectStayVisible() {
        val text = cases("n", "t").joinToString()
        for (expected in listOf("d-1", "c-1", "d-2", "CS", "OTHER", "SAVE_FAILED")) {
            assert(expected in text) { "$expected 不在 toString 里" }
        }
    }
}
