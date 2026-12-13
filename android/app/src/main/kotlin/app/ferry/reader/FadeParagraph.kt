package app.ferry.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.ferry.core.designsystem.AiLabel
import app.ferry.core.domain.fade.FadeLevel

/**
 * 渐隐模式下一段的显示（t-18-fade-ui.md 第 3 节），层级来自 [ReaderParagraph.fadeLevel]，这里不判断层级：
 * - L0：只显示译文，经 AiLabel；L1：译文里已绑定术语换回原文、可点开术语卡，经 AiLabel；
 * - L2（注音在 T-18b）、L3：只显示原文；
 * - 标题、代码、公式段，算不出层级的段落，以及 L0、L1 还没有当前指纹下译文的段落：按对照模式的规则显示原文和提示。
 * L0、L1 段不同时显示原文（第 7 节第 2 条）；译文下面照常列术语使用声明（产品红线"可核查"）。
 */
@Composable
internal fun FadeParagraph(
    paragraph: ReaderParagraph,
    original: @Composable () -> Unit,
    onRetry: () -> Unit,
    onTermClick: (String) -> Unit
) {
    val level = paragraph.fadeLevel
    val translation = paragraph.translation
    val showsTranslation = paragraph.role !in ORIGINAL_ONLY_ROLES &&
        (level == FadeLevel.L0_FULL || level == FadeLevel.L1_TERMS_KEPT)
    when {
        showsTranslation && translation is ParagraphTranslation.Ready ->
            FadeTranslation(translation, keepTerms = level == FadeLevel.L1_TERMS_KEPT, onTermClick)
        // L2、L3，标题 / 代码 / 公式：只有原文；"正在分析术语"等提示只跟着要显示译文的层级或未抽取的段落
        level != null && !showsTranslation -> original()
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            original()
            BilingualPart(translation, onRetry)
        }
    }
}

@Composable
private fun FadeTranslation(
    translation: ParagraphTranslation.Ready,
    keepTerms: Boolean,
    onTermClick: (String) -> Unit
) {
    AiLabel(
        modelId = translation.modelId,
        promptVersion = translation.promptVersion,
        suspectCount = translation.suspectCount
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (keepTerms) {
                Text(
                    text = keptTermsText(translation, onTermClick),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.testTag(ReaderTags.FADE_KEPT_TRANSLATION)
                )
            } else {
                Text(
                    text = translation.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            if (translation.termUsage.isNotEmpty()) TermUsageLine(translation.termUsage)
        }
    }
}

/** L1：换回的原文术语用衬线（英文）字体加下划线，点了弹术语卡（T-16b）。 */
@Composable
private fun keptTermsText(translation: ParagraphTranslation.Ready, onTermClick: (String) -> Unit): AnnotatedString {
    val kept = remember(translation.text, translation.termUsage) {
        keepTermsInTranslation(translation.text, translation.termUsage)
    }
    val style = TextLinkStyles(
        SpanStyle(
            color = MaterialTheme.colorScheme.tertiary,
            fontFamily = FontFamily.Serif,
            textDecoration = TextDecoration.Underline
        )
    )
    return buildAnnotatedString {
        append(kept.text)
        for (span in kept.terms) {
            addLink(LinkAnnotation.Clickable(span.termId, style) { onTermClick(span.termId) }, span.start, span.end)
        }
    }
}
