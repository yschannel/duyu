package app.ferry.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.designsystem.AiLabel
import app.ferry.core.model.SegmentRole

/** 一个段落：原文；对照模式下，原文下方是经过 AiLabel 的译文（只在指纹一致时，data-model.md 第 3 节）。 */
@Composable
fun ParagraphItem(paragraph: ReaderParagraph, mode: ReaderMode, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = paragraph.text,
            style = originalStyle(paragraph.role),
            color = MaterialTheme.colorScheme.onBackground
        )
        if (mode == ReaderMode.BILINGUAL) BilingualPart(paragraph.translation)
    }
}

@Composable
private fun BilingualPart(translation: ParagraphTranslation) {
    when (translation) {
        is ParagraphTranslation.Ready -> AiLabel(
            modelId = translation.modelId,
            promptVersion = translation.promptVersion,
            suspectCount = translation.suspectCount
        ) {
            Text(
                text = translation.text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        // 第 3 节：未抽取的段落显示原文，标注"正在分析术语"
        ParagraphTranslation.Analyzing -> Text(
            text = stringResource(R.string.reader_analyzing_terms),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // 没有当前指纹下的译文：只显示原文
        ParagraphTranslation.Pending -> Unit
    }
}

@Composable
private fun originalStyle(role: SegmentRole): TextStyle {
    val type = MaterialTheme.typography
    return when (role) {
        SegmentRole.HEADING -> type.titleLarge
        SegmentRole.CODE, SegmentRole.FORMULA -> type.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        SegmentRole.CAPTION, SegmentRole.FOOTNOTE -> type.bodySmall
        SegmentRole.DEFINITION, SegmentRole.THEOREM -> type.bodyLarge.copy(fontStyle = FontStyle.Italic)
        SegmentRole.BODY, SegmentRole.LIST_ITEM -> type.bodyLarge
    }
}
