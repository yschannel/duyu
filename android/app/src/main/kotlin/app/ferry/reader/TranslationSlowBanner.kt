package app.ferry.reader

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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

/**
 * 翻译请求等了很久时的提示：服务端单段最长 300 秒（网关超时），用户可以取消。
 * 不用转圈或不确定进度条：无限动画会让截图测试一直等主线程空闲（T-15a 的教训），而且这里也给不出真实进度。
 */
@Composable
fun TranslationSlowBanner(onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.reader_translation_slow),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel, modifier = Modifier.testTag(ReaderTags.TRANSLATION_CANCEL)) {
                Text(stringResource(R.string.reader_translation_cancel))
            }
        }
    }
}
