package app.ferry.course

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.ferry.core.model.Subject
import app.ferry.importer.ImportIntent
import app.ferry.importer.ImportState
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 宿主的副作用：保存成功先刷新主页、Ready 后才清表单；导入请求只发一次；Opened 只导航一次。 */
@RunWith(RobolectricTestRunner::class)
class CourseHostTest {
    @get:Rule
    val rule = createComposeRule()

    private val homeIntents = mutableListOf<CourseHomeIntent>()
    private val formIntents = mutableListOf<NewCourseIntent>()
    private val importIntents = mutableListOf<ImportIntent>()
    private val opened = mutableListOf<String>()

    /** 所有回调按发生顺序记一条，用来断言先后。 */
    private val events = mutableListOf<Any>()

    private var home by mutableStateOf<CourseHomeState>(CourseHomeState.NoCourse)
    private var form by mutableStateOf(NewCourseState())
    private var import by mutableStateOf<ImportState>(ImportState.Idle)
    private var pending by mutableStateOf<ImportRequest?>(null)

    private val ready = CourseHomeState.Ready("c-1", "数据结构", Subject.CS, emptyList())

    private fun launch() = rule.setContent {
        FerryTheme {
            CourseHost(
                CourseHostState(home, form, import, pending),
                CourseHostActions(
                    onHomeIntent = {
                        homeIntents += it
                        events += it
                    },
                    onNewCourseIntent = { formIntents += it },
                    onImportIntent = {
                        importIntents += it
                        events += it
                    },
                    onPickPdf = {},
                    onOpenDocument = { opened += it }
                )
            )
        }
    }

    @Test
    fun savedCourseRefreshesHomeAndClearsTheFormOnlyAfterReady() {
        form = NewCourseState(name = "数据结构", subject = Subject.CS, createdCourseId = "c-1")
        launch()
        rule.waitForIdle()

        assertEquals(listOf<CourseHomeIntent>(CourseHomeIntent.Refresh), homeIntents)
        assertEquals(emptyList<NewCourseIntent>(), formIntents)
        // 还没 Ready：仍显示刚填好的表单，不闪空表单
        rule.onNodeWithTag(CourseTags.NAME_FIELD).assertExists()

        home = ready
        rule.waitForIdle()

        assertEquals(listOf<NewCourseIntent>(NewCourseIntent.Navigated), formIntents)
        rule.onNodeWithTag(CourseTags.IMPORT).assertExists()
    }

    @Test
    fun openedNavigatesOnceEvenWhenOtherStateRecomposes() {
        home = ready
        import = ImportState.Opened("d-1")
        launch()
        rule.waitForIdle()
        home = ready.copy(documents = listOf(CourseDocument("d-1", "Heaps", 3)))
        rule.waitForIdle()

        assertEquals(listOf("d-1"), opened)
        assertEquals(listOf<ImportIntent>(ImportIntent.Navigated), importIntents)

        // 导航后状态回到 Idle，再导入一份：第二次照常打开
        import = ImportState.Idle
        rule.waitForIdle()
        import = ImportState.Opened("d-2")
        rule.waitForIdle()
        assertEquals(listOf("d-1", "d-2"), opened)
    }

    @Test
    fun pendingImportIsPickedOnceAndMarkedStarted() {
        home = ready
        pending = ImportRequest("content://doc/1", "c-1")
        launch()
        rule.waitForIdle()

        // 先交给导入，再清暂存：顺序反了的话，进程恰好此时被回收就丢了这个文件
        assertEquals(
            listOf<Any>(ImportIntent.Picked("content://doc/1", "c-1"), CourseHomeIntent.ImportStarted),
            events
        )

        // 宿主还没把 pending 清成 null 时重组，不再交第二次
        home = ready.copy(documents = listOf(CourseDocument("d-1", "Heaps", 3)))
        rule.waitForIdle()
        assertEquals(2, events.size)
    }
}
