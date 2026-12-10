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

/**
 * 阅读页顶部的一行：术语抽取的进度；一批等得太久时换成等待提示加"取消"；失败原因或"已取消"加"重试"。
 * 原文始终可读，这里不挡内容。等待提示不用转圈：无限动画会让截图测试一直等主线程空闲（T-15a 的教训）。
 */
@Composable
fun AnalysisBanner(status: AnalysisStatus, onRetry: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
        when (status) {
            is AnalysisStatus.Running -> if (status.slow) {
                MessageWithAction(
                    text = stringResource(R.string.reader_analysis_slow, status.done, status.total),
                    action = stringResource(R.string.reader_analysis_cancel),
                    tag = ReaderTags.ANALYSIS_CANCEL,
                    onClick = onCancel
                )
            } else {
                Progress(status)
            }
            is AnalysisStatus.Failed -> MessageWithAction(
                text = stringResource(failureText(status.reason)),
                action = stringResource(R.string.reader_analysis_retry),
                tag = ReaderTags.ANALYSIS_RETRY,
                onClick = onRetry
            )
            AnalysisStatus.Cancelled -> MessageWithAction(
                text = stringResource(R.string.reader_analysis_cancelled),
                action = stringResource(R.string.reader_analysis_retry),
                tag = ReaderTags.ANALYSIS_RETRY,
                onClick = onRetry
            )
        }
    }
}

@Composable
private fun Progress(status: AnalysisStatus.Running) {
    Row(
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
}

@Composable
private fun MessageWithAction(text: String, action: String, tag: String, onClick: () -> Unit) {
    Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
            Text(action)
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
