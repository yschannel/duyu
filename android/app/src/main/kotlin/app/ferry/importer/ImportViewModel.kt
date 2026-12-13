package app.ferry.importer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 导入（UDF / MVI）：选中文件 → 导入中 → 打开文档或显示失败原因。同一时间只导入一个文件。 */
@HiltViewModel
class ImportViewModel @Inject constructor(private val importPdf: ImportPdf) : ViewModel() {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    fun onIntent(intent: ImportIntent) {
        when (intent) {
            is ImportIntent.Picked -> pick(intent.uri, intent.courseId)
            ImportIntent.Dismiss, ImportIntent.Navigated -> _state.value = ImportState.Idle
        }
    }

    private fun pick(uri: String, courseId: String) {
        var started = false
        _state.update { current ->
            started = current != ImportState.Importing
            if (started) ImportState.Importing else current
        }
        if (!started) return
        viewModelScope.launch { _state.value = importPdf.import(uri, courseId).toState() }
    }
}
