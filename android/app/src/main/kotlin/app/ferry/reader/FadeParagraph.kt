package app.ferry.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.ferry.core.designsystem.AiLabel
import app.ferry.core.domain.fade.FadeLevel

/**
 * 渐隐模式下一段的显示（t-18-fade-ui.md 第 3 节），层级来自 [ReaderParagraph.fadeLevel]，这里不判断层级：
 * - L0：只显示译文，经 AiLabel；L1：译文里已绑定术语换回原文（点状下划线、可点开术语卡），经 AiLabel；
 * - L2：原文，未掌握的术语正上方注本课译名、点状下划线、可点开术语卡；L3：只有原文，无任何标记；
 * - 标题、代码、公式段保持原样（[original]），算不出层级的段落，以及 L0、L1 还没有当前指纹下译文的段落：
 *   按对照模式的规则显示原文和提示。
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
    val body = paragraph.role !in ORIGINAL_ONLY_ROLES
    val showsTranslation = body && (level == FadeLevel.L0_FULL || level == FadeLevel.L1_TERMS_KEPT)
    when {
        showsTranslation && translation is ParagraphTranslation.Ready ->
            FadeTranslation(translation, keepTerms = level == FadeLevel.L1_TERMS_KEPT, onTermClick)
        body && level == FadeLevel.L2_GLOSSED -> GlossedOriginal(paragraph, onTermClick)
        body && level == FadeLevel.L3_ORIGINAL -> Text(
            text = paragraph.text,
            style = originalStyle(paragraph.role),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.testTag(ReaderTags.FADE_PLAIN_ORIGINAL)
        )
        // 标题 / 代码 / 公式：保持原样；"正在分析术语"等提示只跟着要显示译文的层级或未抽取的段落
        level != null && !showsTranslation -> original()
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            original()
            BilingualPart(translation, onRetry)
        }
    }
}

/** L2：原文行高拉大，未掌握的术语（有 gloss 的）上方注本课译名；读屏读到的是"术语（译名）"。 */
@Composable
private fun GlossedOriginal(paragraph: ReaderParagraph, onTermClick: (String) -> Unit) {
    val glossed = remember(paragraph.text, paragraph.terms) { glossedSpans(paragraph.text, paragraph.terms) }
    val description = remember(paragraph.text, glossed) { glossedDescription(paragraph.text, glossed) }
    MarkedText(
        text = linked(paragraph.text, glossed, termLinkStyle(), onTermClick),
        marks = glossed,
        style = glossedLineStyle(originalStyle(paragraph.role)),
        modifier = Modifier
            .testTag(ReaderTags.FADE_GLOSSED_ORIGINAL)
            .semantics { contentDescription = description }
    )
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
                val kept = remember(translation.text, translation.termUsage) {
                    keepTermsInTranslation(translation.text, translation.termUsage)
                }
                // L1：换回的原文术语用衬线（英文）字体、点状下划线，点了弹术语卡（T-16b）
                val style = termLinkStyle(FontFamily.Serif)
                MarkedText(
                    text = linked(kept.text, kept.terms, style, onTermClick),
                    marks = kept.terms,
                    style = MaterialTheme.typography.bodyLarge,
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

/** 术语链接只改颜色（和字体），下划线由 [MarkedText] 画成点状。 */
@Composable
private fun termLinkStyle(fontFamily: FontFamily? = null) =
    TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.tertiary, fontFamily = fontFamily))

private fun linked(
    text: String,
    spans: List<TermSpan>,
    style: TextLinkStyles,
    onTermClick: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    append(text)
    for (span in spans) {
        addLink(LinkAnnotation.Clickable(span.termId, style) { onTermClick(span.termId) }, span.start, span.end)
    }
}
