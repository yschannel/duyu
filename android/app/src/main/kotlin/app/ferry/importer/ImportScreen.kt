package app.ferry.importer

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.placeholder.PlaceholderScreen

/**
 * 导入入口（T-15a 的最小入口，T-16 做课程主页时替换）：空闲时是占位页加"导入 PDF"按钮，
 * 导入中显示进度，失败时说明原因，可以重新选择或返回。打开文档由宿主在 [ImportState.Opened] 时完成。
 */
@Composable
fun ImportScreen(state: ImportState, onPickPdf: () -> Unit, onIntent: (ImportIntent) -> Unit) {
    when (state) {
        ImportState.Idle, is ImportState.Opened -> PlaceholderScreen(onImportPdf = onPickPdf)
        ImportState.Importing -> CenteredColumn {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.import_in_progress),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        is ImportState.Failed -> CenteredColumn {
            Text(
                text = stringResource(R.string.import_failed_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = stringResource(failureText(state.reason)),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(onClick = onPickPdf) { Text(stringResource(R.string.import_pick_again)) }
            TextButton(
                onClick = { onIntent(ImportIntent.Dismiss) },
                modifier = Modifier.testTag(ImportTags.DISMISS)
            ) { Text(stringResource(R.string.import_back)) }
        }
    }
}

@Composable
private fun CenteredColumn(content: @Composable () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) { content() }
    }
}

@StringRes
private fun failureText(reason: ImportFailure): Int = when (reason) {
    ImportFailure.SCANNED -> R.string.import_failed_scanned
    ImportFailure.TOO_MANY_PAGES -> R.string.import_failed_too_many_pages
    ImportFailure.ENCRYPTED -> R.string.import_failed_encrypted
    ImportFailure.UNREADABLE -> R.string.import_failed_unreadable
    ImportFailure.TOO_LARGE -> R.string.import_failed_too_large
    ImportFailure.READ_FAILED -> R.string.import_failed_read
}
