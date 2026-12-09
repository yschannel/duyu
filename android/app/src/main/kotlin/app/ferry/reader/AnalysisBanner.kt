package app.ferry.reader

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.importer.AnalysisFailure

/** 阅读页顶部的一行：术语抽取的进度，或失败原因加"重试"。原文始终可读，这里不挡内容。 */
@Composable
fun AnalysisBanner(status: AnalysisStatus, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
        when (status) {
            is AnalysisStatus.Running -> Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.reader_analysis_running, status.done, status.total),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { if (status.total == 0) 0f else status.done.toFloat() / status.total },
                    modifier = Modifier.weight(1f)
                )
            }
            is AnalysisStatus.Failed -> Row(
                modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(failureText(status.reason)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRetry, modifier = Modifier.testTag(ReaderTags.ANALYSIS_RETRY)) {
                    Text(stringResource(R.string.reader_analysis_retry))
                }
            }
        }
    }
}

@StringRes
private fun failureText(reason: AnalysisFailure): Int = when (reason) {
    AnalysisFailure.OFFLINE -> R.string.reader_analysis_failed_offline
    AnalysisFailure.UNAUTHORIZED -> R.string.reader_analysis_failed_unauthorized
    AnalysisFailure.BUSY -> R.string.reader_analysis_failed_busy
    AnalysisFailure.REJECTED -> R.string.reader_analysis_failed_rejected
}
