package app.ferry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import app.ferry.core.database.FerryDatabase
import app.ferry.course.CourseHomeIntent
import app.ferry.course.CourseHomeScreen
import app.ferry.course.CourseHomeState
import app.ferry.course.CourseHomeViewModel
import app.ferry.course.NewCourseIntent
import app.ferry.course.NewCourseScreen
import app.ferry.course.NewCourseViewModel
import app.ferry.debug.DemoDocument
import app.ferry.importer.ImportIntent
import app.ferry.importer.ImportScreen
import app.ferry.importer.ImportState
import app.ferry.importer.ImportViewModel
import app.ferry.reader.ReaderScreen
import app.ferry.reader.ReaderViewModel
import app.ferry.ui.theme.FerryTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * 唯一的 Activity（单 Activity 架构）。intent 带 [ReaderViewModel.ARG_DOC_ID] 时打开阅读页；否则显示当前课程的
 * 主页（T-16a），还没有课程时先显示新建课程页。主页上用系统文件选择器选一个 PDF 导入这门课，导入后、或点列表里的
 * 文档时，以新的 intent 打开阅读页；从阅读页返回时刷新文档列表。
 * debug 构建带 [DemoDocument.EXTRA] 时先写入示例文档再打开（手动截图用）。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var database: FerryDatabase

    // 由 intent extras 提供 SavedStateHandle 里的 docId；只在确实要打开阅读页时才创建
    private val readerViewModel: ReaderViewModel by viewModels()
    private val importViewModel: ImportViewModel by viewModels()
    private val courseHomeViewModel: CourseHomeViewModel by viewModels()
    private val newCourseViewModel: NewCourseViewModel by viewModels()

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val course = courseHomeViewModel.state.value as? CourseHomeState.Ready
        if (uri != null && course != null) {
            importViewModel.onIntent(ImportIntent.Picked(uri.toString(), course.courseId))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent.getBooleanExtra(DemoDocument.EXTRA, false) && !intent.hasExtra(ReaderViewModel.ARG_DOC_ID)) {
            lifecycleScope.launch {
                val docId = DemoDocument.seed(database)
                if (docId != null) intent.putExtra(ReaderViewModel.ARG_DOC_ID, docId)
                showContent()
            }
        } else {
            showContent()
        }
    }

    override fun onResume() {
        super.onResume()
        // 从阅读页返回（含刚导入的文档）时刷新列表；阅读页自己的 Activity 不建课程的 ViewModel
        if (!intent.hasExtra(ReaderViewModel.ARG_DOC_ID)) {
            courseHomeViewModel.onIntent(CourseHomeIntent.Refresh)
        }
    }

    private fun showContent() {
        val openReader = intent.hasExtra(ReaderViewModel.ARG_DOC_ID)
        setContent {
            FerryTheme {
                if (openReader) {
                    val state by readerViewModel.state.collectAsState()
                    ReaderScreen(state = state, onIntent = readerViewModel::onIntent)
                } else {
                    CourseHost()
                }
            }
        }
    }

    @Composable
    private fun CourseHost() {
        val home by courseHomeViewModel.state.collectAsState()
        val newCourse by newCourseViewModel.state.collectAsState()
        // 保存成功：先刷新主页；主页读到课程后再清空表单，免得中间闪一下空表单
        LaunchedEffect(newCourse.createdCourseId) {
            if (newCourse.createdCourseId != null) courseHomeViewModel.onIntent(CourseHomeIntent.Refresh)
        }
        LaunchedEffect(home, newCourse.createdCourseId) {
            if (home is CourseHomeState.Ready && newCourse.createdCourseId != null) {
                newCourseViewModel.onIntent(NewCourseIntent.Navigated)
            }
        }
        when (val state = home) {
            CourseHomeState.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            CourseHomeState.NoCourse -> NewCourseScreen(state = newCourse, onIntent = newCourseViewModel::onIntent)
            is CourseHomeState.Ready -> ImportHost(state)
        }
    }

    @Composable
    private fun ImportHost(course: CourseHomeState.Ready) {
        val state by importViewModel.state.collectAsState()
        LaunchedEffect(state) {
            val opened = state as? ImportState.Opened ?: return@LaunchedEffect
            importViewModel.onIntent(ImportIntent.Navigated)
            openDocument(opened.docId)
        }
        val pick = { pickPdf.launch(arrayOf(PDF_MIME)) }
        when (state) {
            ImportState.Importing, is ImportState.Failed ->
                ImportScreen(state = state, onPickPdf = pick, onIntent = importViewModel::onIntent)
            ImportState.Idle, is ImportState.Opened ->
                CourseHomeScreen(state = course, onImportPdf = pick, onOpenDocument = ::openDocument)
        }
    }

    private fun openDocument(docId: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(ReaderViewModel.ARG_DOC_ID, docId))
    }

    private companion object {
        const val PDF_MIME = "application/pdf"
    }
}
