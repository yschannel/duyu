package app.ferry.course

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.model.Subject

/** 新建课程（F1 必做）：课程名、学科二选一、保存。进入课程主页由宿主在 [NewCourseState.createdCourseId] 非空时完成。 */
@Composable
fun NewCourseScreen(state: NewCourseState, onIntent: (NewCourseIntent) -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.course_new_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = stringResource(R.string.course_new_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            NameField(state, onIntent)
            SubjectChoice(state, onIntent)
            if (NewCourseError.SAVE_FAILED in state.errors) {
                Text(
                    text = stringResource(R.string.course_save_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Button(
                onClick = { onIntent(NewCourseIntent.Save) },
                enabled = !state.saving,
                modifier = Modifier.fillMaxWidth().testTag(CourseTags.SAVE)
            ) { Text(stringResource(R.string.course_save)) }
        }
    }
}

@Composable
private fun NameField(state: NewCourseState, onIntent: (NewCourseIntent) -> Unit) {
    val blank = NewCourseError.NAME_BLANK in state.errors
    OutlinedTextField(
        value = state.name,
        onValueChange = { onIntent(NewCourseIntent.NameChanged(it)) },
        label = { Text(stringResource(R.string.course_name_label)) },
        placeholder = { Text(stringResource(R.string.course_name_placeholder)) },
        isError = blank,
        supportingText = if (blank) {
            { Text(stringResource(R.string.course_name_blank)) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth().testTag(CourseTags.NAME_FIELD)
    )
}

@Composable
private fun SubjectChoice(state: NewCourseState, onIntent: (NewCourseIntent) -> Unit) {
    Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.course_subject_label),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        Subject.entries.forEach { subject ->
            SubjectRow(subject, selected = state.subject == subject) {
                onIntent(NewCourseIntent.SubjectChosen(subject))
            }
        }
        if (NewCourseError.SUBJECT_MISSING in state.errors) {
            Text(
                text = stringResource(R.string.course_subject_missing),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun SubjectRow(subject: Subject, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .testTag(subjectTag(subject))
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = stringResource(subjectLabel(subject)),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

private fun subjectTag(subject: Subject): String = when (subject) {
    Subject.CS -> CourseTags.SUBJECT_CS
    Subject.OTHER -> CourseTags.SUBJECT_OTHER
}

@StringRes
internal fun subjectLabel(subject: Subject): Int = when (subject) {
    Subject.CS -> R.string.course_subject_cs
    Subject.OTHER -> R.string.course_subject_other
}
