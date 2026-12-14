package app.ferry.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.designsystem.AiLabel
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.TermUsage

/**
 * 一个段落：原文；对照模式下，原文下方是经过 AiLabel 的译文（只在指纹一致时，data-model.md 第 3 节）；
 * 渐隐模式按层级显示（[FadeParagraph]）。
 */
@Composable
fun ParagraphItem(
    paragraph: ReaderParagraph,
    mode: ReaderMode,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onTermClick: (String) -> Unit = {}
) {
    val original = @Composable {
        Text(
            text = highlightedTerms(paragraph, onTermClick),
            style = originalStyle(paragraph.role),
            color = MaterialTheme.colorScheme.onBackground
        )
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (mode) {
            ReaderMode.ORIGINAL -> original()
            ReaderMode.BILINGUAL -> {
                original()
                BilingualPart(paragraph.translation, onRetry)
            }
            ReaderMode.FADE -> FadeParagraph(paragraph, original, onRetry, onTermClick)
        }
    }
}

@Composable
internal fun BilingualPart(translation: ParagraphTranslation, onRetry: () -> Unit) {
    when (translation) {
        is ParagraphTranslation.Ready -> AiLabel(
            modelId = translation.modelId,
            promptVersion = translation.promptVersion,
            suspectCount = translation.suspectCount
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = translation.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                if (translation.termUsage.isNotEmpty()) TermUsageLine(translation.termUsage)
            }
        }
        // 第 3 节：未抽取的段落显示原文，标注"正在分析术语"
        ParagraphTranslation.Analyzing -> Hint(stringResource(R.string.reader_analyzing_terms))
        ParagraphTranslation.Waiting -> Hint(stringResource(R.string.reader_translating))
        // backend-api.md 第 0 节：CONTENT_BLOCKED 显示原文，标注"无法翻译该段"
        ParagraphTranslation.Blocked -> Hint(
            stringResource(R.string.reader_translation_blocked),
            MaterialTheme.colorScheme.error
        )
        // 第 5 节：没有缓存的段落显示原文，标注"暂时无法翻译"
        ParagraphTranslation.Unavailable -> Row(verticalAlignment = Alignment.CenterVertically) {
            Hint(stringResource(R.string.reader_translation_unavailable))
            TextButton(onClick = onRetry, modifier = Modifier.testTag(ReaderTags.TRANSLATION_RETRY)) {
                Text(stringResource(R.string.reader_translation_retry))
            }
        }
        // 没有当前指纹下的译文、还没请求：只显示原文
        ParagraphTranslation.Pending -> Unit
    }
}

/** 术语使用声明（AGENTS.md 第 5 节"可核查"）：每个术语按约定译名还是没按，逐条列出。 */
@Composable
internal fun TermUsageLine(usages: List<TermUsage>) {
    val label = stringResource(R.string.reader_term_usage_label)
    val items = usages.map { u ->
        val res = if (u.matched) R.string.reader_term_usage_item else R.string.reader_term_usage_unmatched
        stringResource(res, u.source, u.usedTranslation)
    }
    Text(
        text = "$label：${items.joinToString("；")}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text = text, style = MaterialTheme.typography.labelSmall, color = color)
}

/**
 * 已绑定的术语加下划线、可点（F7）：点了弹出术语卡。越界、空、和前一处重叠的区间跳过（重叠的链接无法同时点）。
 * 没有术语时原样返回纯文本。
 */
@Composable
private fun highlightedTerms(paragraph: ReaderParagraph, onTermClick: (String) -> Unit): AnnotatedString {
    val text = paragraph.text
    if (paragraph.terms.isEmpty()) return AnnotatedString(text)
    val style = TextLinkStyles(
        SpanStyle(
            color = MaterialTheme.colorScheme.tertiary,
            fontWeight = FontWeight.Medium,
            textDecoration = TextDecoration.Underline
        )
    )
    return buildAnnotatedString {
        append(text)
        var lastEnd = 0
        for (span in paragraph.terms.sortedBy { it.start }) {
            if (span.start < lastEnd || span.start >= span.end || span.end > text.length) continue
            addLink(LinkAnnotation.Clickable(span.termId, style) { onTermClick(span.termId) }, span.start, span.end)
            lastEnd = span.end
        }
    }
}

@Composable
internal fun originalStyle(role: SegmentRole): TextStyle {
    val type = MaterialTheme.typography
    return when (role) {
        SegmentRole.HEADING -> type.titleLarge
        SegmentRole.CODE, SegmentRole.FORMULA -> type.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        SegmentRole.CAPTION, SegmentRole.FOOTNOTE -> type.bodySmall
        SegmentRole.DEFINITION, SegmentRole.THEOREM -> type.bodyLarge.copy(fontStyle = FontStyle.Italic)
        SegmentRole.BODY, SegmentRole.LIST_ITEM -> type.bodyLarge
    }
}
