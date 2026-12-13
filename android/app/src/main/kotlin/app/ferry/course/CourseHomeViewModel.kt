package app.ferry.course

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 课程主页（UDF / MVI）：读当前课程和本课文档。没有当前课程时为 [CourseHomeState.NoCourse]，宿主显示新建课程页。
 * 刷新时不回到 Loading，列表不闪；新的刷新取消还没完成的上一次，结果不会被旧的覆盖。
 *
 * 选中的文件先暂存在 [heldPickedUri]，主页 Ready 后按当前课程发出 [pendingImport]；宿主交给导入后发
 * [CourseHomeIntent.ImportStarted] 清掉。没有当前课程时文件无处可去，丢掉。
 * 不用 SavedStateHandle：它会混入外部启动 Intent 的 extras（Codex 第 2 轮 P1-1）。跨进程回收由 Activity 经
 * [PickedPdfState] 保存、恢复后再发一次 [CourseHomeIntent.PdfPicked]。
 */
@HiltViewModel
class CourseHomeViewModel @Inject constructor(private val source: CourseHomeSource) : ViewModel() {
    private val _state = MutableStateFlow<CourseHomeState>(CourseHomeState.Loading)
    val state: StateFlow<CourseHomeState> = _state.asStateFlow()
    private val _pendingImport = MutableStateFlow<ImportRequest?>(null)
    val pendingImport: StateFlow<ImportRequest?> = _pendingImport.asStateFlow()
    private var loading: Job? = null

    /** 选中、还没交给导入的文件；只由 [CourseHomeIntent.PdfPicked] 写入。 */
    var heldPickedUri: String? = null
        private set

    init {
        load()
    }

    fun onIntent(intent: CourseHomeIntent) {
        when (intent) {
            CourseHomeIntent.Refresh -> load()
            is CourseHomeIntent.PdfPicked -> {
                heldPickedUri = intent.uri
                publishPending()
            }
            CourseHomeIntent.ImportStarted -> {
                heldPickedUri = null
                _pendingImport.value = null
            }
        }
    }

    private fun load() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val course = source.current()
            _state.value = if (course == null) {
                CourseHomeState.NoCourse
            } else {
                CourseHomeState.Ready(course.id, course.name, course.subject, source.documents(course.id))
            }
            publishPending()
        }
    }

    private fun publishPending() {
        val uri = heldPickedUri ?: return
        when (val home = _state.value) {
            CourseHomeState.Loading -> Unit
            CourseHomeState.NoCourse -> {
                heldPickedUri = null
                _pendingImport.value = null
            }
            is CourseHomeState.Ready -> _pendingImport.value = ImportRequest(uri, home.courseId)
        }
    }
}
