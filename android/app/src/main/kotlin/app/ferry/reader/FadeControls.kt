package app.ferry.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ferry.R
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import kotlin.math.roundToInt

/** 滑杆从左到右的 5 档（t-18-fade-ui.md 第 5 节）。 */
internal val DENSITY_STEPS: List<Density> = listOf(Density.Auto) + FadeLevel.entries.map { Density.Manual(it) }

private val LEVEL_LABELS = listOf("L0", "L1", "L2", "L3")

/**
 * 渐隐模式的底栏：密度滑杆（自动 / L0–L3）和"累了"按钮。累了期间滑杆变灰、不可拖，停在累之前那一档；
 * 自动档且冷启动时滑杆下方一行小字提示。
 */
@Composable
internal fun DensityBar(state: ReaderState, onIntent: (ReaderIntent) -> Unit) {
    val tired = state.density == Density.Tired
    val shown = if (tired) state.densityBeforeTired ?: Density.Auto else state.density
    val index = DENSITY_STEPS.indexOf(shown).coerceAtLeast(0)
    val labels = listOf(stringResource(R.string.reader_density_auto)) + LEVEL_LABELS
    val currentOnIntent by rememberUpdatedState(onIntent)
    val stateText = if (tired) stringResource(R.string.reader_density_tired_state) else labels[index]
    Surface(tonalElevation = 2.dp) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            // 第一行：标题和"累了"；滑杆独占一整行（窄屏、大字号时刻度文字才放得下）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.reader_density_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TiredButton(tired, onClick = {
                    currentOnIntent(if (tired) ReaderIntent.ResumeFade else ReaderIntent.Tired)
                })
            }
            Slider(
                value = index.toFloat(),
                onValueChange = { v ->
                    val step = DENSITY_STEPS[v.roundToInt().coerceIn(DENSITY_STEPS.indices)]
                    if (step != shown) currentOnIntent(ReaderIntent.SetDensity(step))
                },
                enabled = !tired,
                valueRange = 0f..(DENSITY_STEPS.size - 1).toFloat(),
                steps = DENSITY_STEPS.size - 2,
                modifier = Modifier.testTag(ReaderTags.DENSITY_SLIDER).semantics { stateDescription = stateText }
            )
            StepLabels(labels, selected = index, dimmed = tired)
            if (!tired && state.density == Density.Auto && state.coldStart) {
                Text(
                    stringResource(R.string.reader_density_cold_start),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(ReaderTags.COLD_START_HINT)
                )
            }
        }
    }
}

/**
 * 每档的文字居中对准滑杆上对应的刻度点：刻度点从轨道两端各缩进 [SLIDER_TICK_INSET] 起等距排开；
 * 文字不换行；大字号挤在一起时按 L2 注释的避让规则（[placeGlosses]）错开，不重叠、不出左右边界。
 */
@Composable
private fun StepLabels(labels: List<String>, selected: Int, dimmed: Boolean) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            labels.forEachIndexed { i, label ->
                val strong = i == selected && !dimmed
                val colors = MaterialTheme.colorScheme
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (strong) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    ) { measurables, constraints ->
        val texts = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = constraints.maxWidth
        val inset = SLIDER_TICK_INSET.roundToPx()
        val spacing = (width - 2 * inset).toFloat() / (texts.size - 1).coerceAtLeast(1)
        val slots = texts.mapIndexed { i, text -> GlossSlot(inset + spacing * i, text.width.toFloat()) }
        val lefts = placeGlosses(slots, width.toFloat(), STEP_LABEL_GAP.toPx())
        layout(width, texts.maxOf { it.height }) {
            texts.forEachIndexed { i, text -> text.place(lefts[i].roundToInt(), 0) }
        }
    }
}

/** M3 Slider 的刻度点离滑杆左右边的距离（由截图核对：轨道两端的圆角里）。 */
private val SLIDER_TICK_INSET = 13.dp

/** 相邻两档文字之间至少留这么宽。 */
private val STEP_LABEL_GAP = 4.dp

/** 月亮图标 +"累了"；累了期间是填充样式，再点一次等于"恢复渐隐"。 */
@Composable
private fun TiredButton(tired: Boolean, onClick: () -> Unit) {
    val content: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            MoonIcon(MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.reader_tired))
        }
    }
    val modifier = Modifier.padding(start = 12.dp).testTag(ReaderTags.TIRED_BUTTON)
    if (tired) {
        FilledTonalButton(onClick = onClick, modifier = modifier) { content() }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { content() }
    }
}

/** 弯月：一个实心圆被稍偏的圆挖掉一块（不引入图标库）。 */
@Composable
private fun MoonIcon(color: Color) {
    Canvas(modifier = Modifier.size(16.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val r = size.minDimension / 2
        drawCircle(color = color, radius = r)
        drawCircle(
            color = Color.Transparent,
            radius = r * MOON_CUT_RADIUS,
            center = Offset(center.x + r * MOON_CUT_DX, center.y - r * MOON_CUT_DY),
            blendMode = BlendMode.Clear
        )
    }
}

/** 弯月挖掉的那个圆：半径和圆心偏移（相对月亮半径）。 */
private const val MOON_CUT_RADIUS = 0.85f
private const val MOON_CUT_DX = 0.55f
private const val MOON_CUT_DY = 0.35f

/** 列表上方的"今天累了"横幅和"恢复渐隐"。 */
@Composable
internal fun TiredBanner(onResume: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.testTag(ReaderTags.TIRED_BANNER)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.reader_tired_banner),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onResume, modifier = Modifier.testTag(ReaderTags.RESUME_FADE)) {
                Text(stringResource(R.string.reader_resume_fade))
            }
        }
    }
}

/**
 * 密度和累之前那一档存进 Activity 的保存状态（rememberSaveable），进程重建后交还给新的 ViewModel
 * （[ReaderIntent.RestoreDensity]）；不放 SavedStateHandle，启动 Intent 的 extras 进不来（本人 12/14 定）。
 * 重新打开文档是新的导航项，保存状态是空的，回到自动。
 */
@Composable
internal fun RestoreDensityAfterProcessDeath(
    density: Density,
    beforeTired: Density?,
    onIntent: (ReaderIntent) -> Unit
) {
    var saved by rememberSaveable { mutableStateOf<String?>(null) }
    val restored = remember { saved }
    val currentOnIntent by rememberUpdatedState(onIntent)
    LaunchedEffect(Unit) {
        val parts = restored?.split(SEPARATOR) ?: return@LaunchedEffect
        val value = decodeDensity(parts.first()) ?: return@LaunchedEffect
        currentOnIntent(ReaderIntent.RestoreDensity(value, parts.getOrNull(1)?.let(::decodeDensity)))
    }
    SideEffect { saved = listOfNotNull(density, beforeTired).joinToString(SEPARATOR) { encodeDensity(it) } }
}

private const val SEPARATOR = ","
