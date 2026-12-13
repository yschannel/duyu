package app.ferry.term

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.ferry.core.designsystem.AiLabel
import app.ferry.core.model.Authority

/**
 * 术语卡的内容：原词、本课译名与释义、来源层级、阅读出处（文档 + 页码 + 原句），点出处跳回原句。
 * 来源为 MODEL 的义项是 AI 生成的，经 [AiLabel] 展示；Sense 不记模型 ID 和提示词版本，显示"未记录"（本人 12/13 决定）。
 */
@Composable
fun TermCardView(state: TermCardState, onJumpToSource: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag(TermCardTags.CARD),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state) {
                TermCardState.Loading -> Hint(stringResource(R.string.term_card_loading))
                TermCardState.Missing -> Hint(stringResource(R.string.term_card_missing))
                is TermCardState.Ready -> CardBody(state.card, onJumpToSource)
            }
            TextButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.End).testTag(TermCardTags.CLOSE)
            ) { Text(stringResource(R.string.term_card_close)) }
        }
    }
}

@Composable
private fun CardBody(card: TermCard, onJumpToSource: () -> Unit) {
    val sense = card.sense
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = sense.lemma, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        AuthorityChip(sense.authority)
    }
    if (sense.authority == Authority.MODEL) {
        val notRecorded = stringResource(R.string.term_card_not_recorded)
        AiLabel(
            modelId = stringResource(R.string.term_card_model, notRecorded),
            promptVersion = stringResource(R.string.term_card_prompt, notRecorded)
        ) { SenseText(sense) }
    } else {
        SenseText(sense)
    }
    card.source?.let { SourceBlock(card.docTitle, it, onJumpToSource) }
}

@Composable
private fun SenseText(sense: TermSense) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = sense.translation,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(text = sense.gloss, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AuthorityChip(authority: Authority) {
    val label = when (authority) {
        Authority.PERSONAL -> R.string.term_authority_personal
        Authority.COURSE -> R.string.term_authority_course
        Authority.STANDARD -> R.string.term_authority_standard
        Authority.MODEL -> R.string.term_authority_model
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** 阅读出处：整块可点，点了跳回原句所在段落。 */
@Composable
private fun SourceBlock(docTitle: String, source: TermSourceRef, onJumpToSource: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onJumpToSource).testTag(TermCardTags.SOURCE)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.term_card_source, docTitle, source.page),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(text = source.sentence, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.term_card_jump),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
