package app.ferry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import app.ferry.core.database.FerryDatabase
import app.ferry.debug.DemoDocument
import app.ferry.placeholder.PlaceholderScreen
import app.ferry.reader.ReaderScreen
import app.ferry.reader.ReaderViewModel
import app.ferry.ui.theme.FerryTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * 唯一的 Activity（单 Activity 架构）。课程 / 文档列表还没有：intent 带 [ReaderViewModel.ARG_DOC_ID] 时打开阅读页，
 * 否则显示占位页。debug 构建带 [DemoDocument.EXTRA] 时先写入示例文档再打开（手动截图用）。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var database: FerryDatabase

    // 由 intent extras 提供 SavedStateHandle 里的 docId；只在确实要打开阅读页时才创建
    private val readerViewModel: ReaderViewModel by viewModels()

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
                    PlaceholderScreen()
                }
            }
        }
    }
}
