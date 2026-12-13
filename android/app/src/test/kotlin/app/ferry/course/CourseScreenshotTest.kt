package app.ferry.course

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ferry.core.model.Subject
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 新建课程、课程主页（有文档 / 空）的截图；手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。
 * 新建课程页取"点了保存但没填"的状态，两条校验提示都在图里。动画时钟暂停，结果每次一样。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CourseScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun capture(name: String, dark: Boolean, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { FerryTheme(darkTheme = dark) { content() } }
        rule.mainClock.advanceTimeBy(FROZEN_AT_MILLIS)
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private val invalidForm = NewCourseState(
        name = " ",
        errors = setOf(NewCourseError.NAME_BLANK, NewCourseError.SUBJECT_MISSING)
    )

    private val withDocuments = CourseHomeState.Ready(
        courseId = "c-1",
        name = "数据结构",
        subject = Subject.CS,
        documents = listOf(
            CourseDocument("d-2", "Chapter 4 Priority Queues and Binary Heaps", pageCount = 18),
            CourseDocument("d-1", "Chapter 3 Balanced Search Trees", pageCount = 24)
        )
    )

    private val empty = withDocuments.copy(documents = emptyList())

    @Composable
    private fun NewCourse() = NewCourseScreen(state = invalidForm, onIntent = {})

    @Composable
    private fun Home(state: CourseHomeState.Ready) = CourseHomeScreen(state, onImportPdf = {}, onOpenDocument = {})

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun newCoursePhoneLight() = capture("course_new_phone_light", dark = false) { NewCourse() }

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun newCoursePhoneDark() = capture("course_new_phone_dark", dark = true) { NewCourse() }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun homePhoneLight() = capture("course_home_phone_light", dark = false) { Home(withDocuments) }

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun homePhoneDark() = capture("course_home_phone_dark", dark = true) { Home(withDocuments) }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun homeEmptyPhoneLight() = capture("course_home_empty_phone_light", dark = false) { Home(empty) }

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun homeEmptyPhoneDark() = capture("course_home_empty_phone_dark", dark = true) { Home(empty) }

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
        const val FROZEN_AT_MILLIS = 500L
    }
}
