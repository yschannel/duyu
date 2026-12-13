package app.ferry.course

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.ferry.core.model.Subject
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 页面上的操作发出对应的意图：输入课程名、选学科、保存；主页点导入、点文档。 */
@RunWith(RobolectricTestRunner::class)
class CourseUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun newCourseFormSendsIntents() {
        val sent = mutableListOf<NewCourseIntent>()
        rule.setContent { FerryTheme { NewCourseScreen(NewCourseState(), onIntent = { sent += it }) } }

        rule.onNodeWithTag(CourseTags.NAME_FIELD).performTextInput("OS")
        rule.onNodeWithTag(CourseTags.SUBJECT_OTHER).performClick()
        rule.onNodeWithTag(CourseTags.SUBJECT_CS).performClick()
        rule.onNodeWithTag(CourseTags.SAVE).performClick()

        assertEquals(
            listOf(
                NewCourseIntent.NameChanged("OS"),
                NewCourseIntent.SubjectChosen(Subject.OTHER),
                NewCourseIntent.SubjectChosen(Subject.CS),
                NewCourseIntent.Save
            ),
            sent
        )
    }

    @Test
    fun homeImportAndOpenDocument() {
        var imports = 0
        val opened = mutableListOf<String>()
        val state = CourseHomeState.Ready("c-1", "数据结构", Subject.CS, listOf(CourseDocument("d-1", "Heaps", 3)))
        rule.setContent {
            FerryTheme { CourseHomeScreen(state, onImportPdf = { imports++ }, onOpenDocument = { opened += it }) }
        }

        rule.onNodeWithTag(CourseTags.IMPORT).performClick()
        rule.onNodeWithTag(CourseTags.DOCUMENT_PREFIX + "d-1").performClick()

        assertEquals(1, imports)
        assertEquals(listOf("d-1"), opened)
    }
}
