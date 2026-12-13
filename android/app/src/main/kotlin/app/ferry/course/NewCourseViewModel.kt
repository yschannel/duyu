package app.ferry.course

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 新建课程（F1 必做，UDF / MVI）：填课程名、选学科 → 保存 → 交给宿主进入课程主页。同一时间只保存一次。 */
@HiltViewModel
class NewCourseViewModel @Inject constructor(private val createCourse: CreateCourse) : ViewModel() {
    private val _state = MutableStateFlow(NewCourseState())
    val state: StateFlow<NewCourseState> = _state.asStateFlow()

    fun onIntent(intent: NewCourseIntent) {
        when (intent) {
            is NewCourseIntent.NameChanged -> _state.update {
                it.copy(name = intent.name, errors = it.errors - NewCourseError.NAME_BLANK)
            }
            is NewCourseIntent.SubjectChosen -> _state.update {
                it.copy(subject = intent.subject, errors = it.errors - NewCourseError.SUBJECT_MISSING)
            }
            NewCourseIntent.Save -> save()
            NewCourseIntent.Navigated -> _state.value = NewCourseState()
        }
    }

    private fun save() {
        val current = _state.value
        if (current.saving || current.createdCourseId != null) return
        val name = normalizeCourseName(current.name)
        val subject = current.subject
        if (name == null || subject == null) {
            _state.value = current.copy(errors = validationErrors(name, current))
            return
        }
        _state.value = current.copy(saving = true, errors = emptySet())
        viewModelScope.launch {
            val course = createCourse.create(name, subject)
            _state.update {
                if (course == null) {
                    it.copy(saving = false, errors = setOf(NewCourseError.SAVE_FAILED))
                } else {
                    it.copy(saving = false, createdCourseId = course.id)
                }
            }
        }
    }

    private fun validationErrors(name: String?, state: NewCourseState): Set<NewCourseError> = buildSet {
        if (name == null) add(NewCourseError.NAME_BLANK)
        if (state.subject == null) add(NewCourseError.SUBJECT_MISSING)
    }
}
