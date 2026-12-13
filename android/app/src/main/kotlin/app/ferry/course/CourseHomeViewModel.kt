package app.ferry.course

import androidx.lifecycle.SavedStateHandle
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
 * 选中的文件先存进 [savedState]（进程在文件选择器期间被回收也不丢），主页 Ready 后按当前课程发出
 * [pendingImport]；宿主交给导入后发 [CourseHomeIntent.ImportStarted] 清掉。没有当前课程时文件无处可去，丢掉。
 */
@HiltViewModel
class CourseHomeViewModel @Inject constructor(
    private val source: CourseHomeSource,
    private val savedState: SavedStateHandle = SavedStateHandle()
) : ViewModel() {
    private val _state = MutableStateFlow<CourseHomeState>(CourseHomeState.Loading)
    val state: StateFlow<CourseHomeState> = _state.asStateFlow()
    private val _pendingImport = MutableStateFlow<ImportRequest?>(null)
    val pendingImport: StateFlow<ImportRequest?> = _pendingImport.asStateFlow()
    private var loading: Job? = null

    init {
        load()
    }

    fun onIntent(intent: CourseHomeIntent) {
        when (intent) {
            CourseHomeIntent.Refresh -> load()
            is CourseHomeIntent.PdfPicked -> {
                savedState[KEY_PICKED_URI] = intent.uri
                publishPending()
            }
            CourseHomeIntent.ImportStarted -> {
                savedState.remove<String>(KEY_PICKED_URI)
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
        val uri = savedState.get<String>(KEY_PICKED_URI) ?: return
        when (val home = _state.value) {
            CourseHomeState.Loading -> Unit
            CourseHomeState.NoCourse -> savedState.remove<String>(KEY_PICKED_URI)
            is CourseHomeState.Ready -> _pendingImport.value = ImportRequest(uri, home.courseId)
        }
    }

    private companion object {
        const val KEY_PICKED_URI = "picked_pdf_uri"
    }
}
