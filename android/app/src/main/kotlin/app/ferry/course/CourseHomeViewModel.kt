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
 */
@HiltViewModel
class CourseHomeViewModel @Inject constructor(private val source: CourseHomeSource) : ViewModel() {
    private val _state = MutableStateFlow<CourseHomeState>(CourseHomeState.Loading)
    val state: StateFlow<CourseHomeState> = _state.asStateFlow()
    private var loading: Job? = null

    init {
        load()
    }

    fun onIntent(intent: CourseHomeIntent) {
        when (intent) {
            CourseHomeIntent.Refresh -> load()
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
        }
    }
}
