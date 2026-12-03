package app.ferry.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * 所有 AI 生成内容的唯一展示入口（产品红线"AI 标识"、"可核查"）：[content] 下方标出"AI 生成"、
 * 模型 ID 和提示词版本；[suspectCount] > 0 时同时标出疑点数（红线"准确优先"：不能静默给出）。
 *
 * T-11 的最小版本。"所有入口都经过 AiLabel"的覆盖测试和断网显示由 T-19 补全。
 */
@Composable
fun AiLabel(
    modelId: String,
    promptVersion: String,
    modifier: Modifier = Modifier,
    suspectCount: Int = 0,
    content: @Composable () -> Unit
) {
    val badge = stringResource(R.string.ai_label_badge)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        content()
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Text(
                text = stringResource(R.string.ai_label_provenance, modelId, promptVersion),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (suspectCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.ai_label_suspects, suspectCount, suspectCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
