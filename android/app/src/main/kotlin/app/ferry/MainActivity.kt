package app.ferry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import app.ferry.core.database.FerryDatabase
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
 * 唯一的 Activity（单 Activity 架构）。课程 / 文档列表还没有（T-16）：intent 带 [ReaderViewModel.ARG_DOC_ID] 时
 * 打开阅读页，否则显示导入入口（T-15a）——用系统文件选择器选一个 PDF，导入后以新的 intent 打开阅读页。
 * debug 构建带 [DemoDocument.EXTRA] 时先写入示例文档再打开（手动截图用）。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var database: FerryDatabase

    // 由 intent extras 提供 SavedStateHandle 里的 docId；只在确实要打开阅读页时才创建
    private val readerViewModel: ReaderViewModel by viewModels()
    private val importViewModel: ImportViewModel by viewModels()

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importViewModel.onIntent(ImportIntent.Picked(uri.toString()))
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

    private fun showContent() {
        val openReader = intent.hasExtra(ReaderViewModel.ARG_DOC_ID)
        setContent {
            FerryTheme {
                if (openReader) {
                    val state by readerViewModel.state.collectAsState()
                    ReaderScreen(state = state, onIntent = readerViewModel::onIntent)
                } else {
                    ImportHost()
                }
            }
        }
    }

    @Composable
    private fun ImportHost() {
        val state by importViewModel.state.collectAsState()
        LaunchedEffect(state) {
            val opened = state as? ImportState.Opened ?: return@LaunchedEffect
            importViewModel.onIntent(ImportIntent.Navigated)
            openDocument(opened.docId)
        }
        ImportScreen(
            state = state,
            onPickPdf = { pickPdf.launch(arrayOf(PDF_MIME)) },
            onIntent = importViewModel::onIntent
        )
    }

    private fun openDocument(docId: String) {
        startActivity(Intent(this, MainActivity::class.java).putExtra(ReaderViewModel.ARG_DOC_ID, docId))
    }

    private companion object {
        const val PDF_MIME = "application/pdf"
    }
}
