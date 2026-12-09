package app.ferry.importer

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 导入入口的截图：空闲（占位页 + 导入按钮）、导入中、导入失败；手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。
 * 基准图提交在 src/test/screenshots/；`verifyRoborazziDebug` 与基准图不一致时失败。
 *
 * "导入中"是无限转圈的动画：截图前等主线程空闲会永远等不到（CI 上截图核对从 0.6 分钟涨到 13 分钟）。
 * 所以暂停动画时钟，只推进固定的帧数再截图，结果每次都一样。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun capture(name: String, dark: Boolean, state: ImportState) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FerryTheme(darkTheme = dark) { ImportScreen(state = state, onPickPdf = {}, onIntent = {}) }
        }
        rule.mainClock.advanceTimeBy(FROZEN_AT_MILLIS)
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun idlePhoneLight() = capture("import_idle_phone_light", dark = false, ImportState.Idle)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun idlePhoneDark() = capture("import_idle_phone_dark", dark = true, ImportState.Idle)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun importingPhoneLight() = capture("import_importing_phone_light", dark = false, ImportState.Importing)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun importingPhoneDark() = capture("import_importing_phone_dark", dark = true, ImportState.Importing)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun failedPhoneLight() =
        capture("import_failed_phone_light", dark = false, ImportState.Failed(ImportFailure.SCANNED))

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun failedPhoneDark() = capture("import_failed_phone_dark", dark = true, ImportState.Failed(ImportFailure.SCANNED))

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"

        /** 推进到这一刻再截图：足够让首帧布局完成，转圈停在固定位置。 */
        const val FROZEN_AT_MILLIS = 500L
    }
}
