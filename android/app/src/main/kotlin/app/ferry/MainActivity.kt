package app.ferry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import app.ferry.core.database.FerryDatabase
import app.ferry.course.CourseHomeIntent
import app.ferry.course.CourseHomeViewModel
import app.ferry.course.CourseHost
import app.ferry.course.CourseHostActions
import app.ferry.course.CourseHostState
import app.ferry.course.NewCourseViewModel
import app.ferry.course.PickedPdfState
import app.ferry.debug.DemoDocument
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

    // 结果可能早于主页 Ready 送达（进程在选择器期间被回收后重建）：交给主页暂存，Ready 后再导入
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) courseHomeViewModel.onIntent(CourseHomeIntent.PdfPicked(uri.toString()))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!intent.hasExtra(ReaderViewModel.ARG_DOC_ID)) restorePickedPdf()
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

    /**
     * 选中还没导入的文件只经 Activity 的保存状态跨进程回收恢复，启动 Intent 的 extras 进不来（PickedPdfState）。
     * 只在课程这一侧调用：阅读页的 Activity 不建课程的 ViewModel。
     */
    private fun restorePickedPdf() {
        val picked = PickedPdfState(savedStateRegistry) { courseHomeViewModel.heldPickedUri }
        picked.restore()?.let { courseHomeViewModel.onIntent(CourseHomeIntent.PdfPicked(it)) }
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
                    CourseHostContent()
                }
            }
        }
    }

    @Composable
    private fun CourseHostContent() {
        val home by courseHomeViewModel.state.collectAsState()
        val pending by courseHomeViewModel.pendingImport.collectAsState()
        val newCourse by newCourseViewModel.state.collectAsState()
        val importState by importViewModel.state.collectAsState()
        CourseHost(
            CourseHostState(home, newCourse, importState, pending),
            CourseHostActions(
                onHomeIntent = courseHomeViewModel::onIntent,
                onNewCourseIntent = newCourseViewModel::onIntent,
                onImportIntent = importViewModel::onIntent,
                onPickPdf = { pickPdf.launch(arrayOf(PDF_MIME)) },
                onOpenDocument = ::openDocument
            )
        )
    }

    private fun openDocument(docId: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(ReaderViewModel.ARG_DOC_ID, docId))
    }

    private companion object {
        const val PDF_MIME = "application/pdf"
    }
}
