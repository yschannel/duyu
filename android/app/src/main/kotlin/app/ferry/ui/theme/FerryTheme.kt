package app.ferry.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 临时配色：core/designsystem 建立后迁过去
private val Ink = Color(0xFF1B1C1A)
private val Paper = Color(0xFFFAFAF7)
private val River = Color(0xFF1F5F8B)
private val Slate = Color(0xFF44474E)
private val NightInk = Color(0xFFE3E3DE)
private val NightPaper = Color(0xFF121412)
private val NightRiver = Color(0xFF9CCAF0)
private val NightRiverDeep = Color(0xFF00344F)
private val NightSlate = Color(0xFFC4C6CF)

private val LightColors = lightColorScheme(
    primary = River,
    onPrimary = Color.White,
    background = Paper,
    onBackground = Ink,
    onSurfaceVariant = Slate
)

private val DarkColors = darkColorScheme(
    primary = NightRiver,
    onPrimary = NightRiverDeep,
    background = NightPaper,
    onBackground = NightInk,
    onSurfaceVariant = NightSlate
)

/** 不用动态取色：截图测试和不同设备上的颜色保持一致。 */
@Composable
fun FerryTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
