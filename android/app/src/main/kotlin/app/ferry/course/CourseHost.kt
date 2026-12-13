package app.ferry.course

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import app.ferry.importer.ImportIntent
import app.ferry.importer.ImportScreen
import app.ferry.importer.ImportState

/**
 * 课程这一侧的宿主（从 MainActivity 抽出，便于测试副作用）：没有当前课程时显示新建课程页，有就显示课程主页，
 * 导入进行中或失败时显示导入页。副作用：
 * - 保存成功先刷新主页；主页读到课程（Ready）后才清空表单，免得中间闪一下空表单；
 * - [pendingImport] 交给导入后发 ImportStarted，只交一次；
 * - 导入得到 Opened 时导航一次，再发 Navigated 让导入回到 Idle。
 */
/** 宿主要读的四份状态。 */
data class CourseHostState(
    val home: CourseHomeState,
    val newCourse: NewCourseState,
    val importState: ImportState,
    val pendingImport: ImportRequest?
)

/** 宿主把事件交回各 ViewModel 和 Activity 的回调。 */
class CourseHostActions(
    val onHomeIntent: (CourseHomeIntent) -> Unit,
    val onNewCourseIntent: (NewCourseIntent) -> Unit,
    val onImportIntent: (ImportIntent) -> Unit,
    val onPickPdf: () -> Unit,
    val onOpenDocument: (String) -> Unit
)

@Composable
fun CourseHost(state: CourseHostState, actions: CourseHostActions) {
    val home = state.home
    val newCourse = state.newCourse
    val importState = state.importState
    val pendingImport = state.pendingImport
    val homeIntent by rememberUpdatedState(actions.onHomeIntent)
    val formIntent by rememberUpdatedState(actions.onNewCourseIntent)
    val importIntent by rememberUpdatedState(actions.onImportIntent)
    val open by rememberUpdatedState(actions.onOpenDocument)

    LaunchedEffect(newCourse.createdCourseId) {
        if (newCourse.createdCourseId != null) homeIntent(CourseHomeIntent.Refresh)
    }
    LaunchedEffect(home is CourseHomeState.Ready, newCourse.createdCourseId) {
        if (home is CourseHomeState.Ready && newCourse.createdCourseId != null) formIntent(NewCourseIntent.Navigated)
    }
    LaunchedEffect(pendingImport) {
        val request = pendingImport ?: return@LaunchedEffect
        importIntent(ImportIntent.Picked(request.uri, request.courseId))
        homeIntent(CourseHomeIntent.ImportStarted)
    }
    LaunchedEffect(importState) {
        val opened = importState as? ImportState.Opened ?: return@LaunchedEffect
        importIntent(ImportIntent.Navigated)
        open(opened.docId)
    }

    when (home) {
        CourseHomeState.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        CourseHomeState.NoCourse -> NewCourseScreen(state = newCourse, onIntent = actions.onNewCourseIntent)
        is CourseHomeState.Ready -> when (importState) {
            ImportState.Importing, is ImportState.Failed ->
                ImportScreen(state = importState, onPickPdf = actions.onPickPdf, onIntent = actions.onImportIntent)
            ImportState.Idle, is ImportState.Opened ->
                CourseHomeScreen(state = home, onImportPdf = actions.onPickPdf, onOpenDocument = actions.onOpenDocument)
        }
    }
}
