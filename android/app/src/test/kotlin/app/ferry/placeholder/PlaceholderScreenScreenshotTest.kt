package app.ferry.placeholder

import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 占位页面的截图测试：手机竖屏，浅色 / 深色各一张（android/AGENTS.md：新页面必须有截图测试）。
 * 基准图提交在 src/test/screenshots/；`verifyRoborazziDebug` 与基准图不一致时失败。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceholderScreenScreenshotTest {
    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun phoneLight() {
        captureRoboImage("src/test/screenshots/placeholder_phone_light.png") {
            FerryTheme(darkTheme = false) { PlaceholderScreen() }
        }
    }

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun phoneDark() {
        captureRoboImage("src/test/screenshots/placeholder_phone_dark.png") {
            FerryTheme(darkTheme = true) { PlaceholderScreen() }
        }
    }

    private companion object {
        // 手机竖屏，约 Pixel 7 的尺寸；限定符顺序固定，night 必须在 dpi 之前
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
    }
}
