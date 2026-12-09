package app.ferry.importer

import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 导入入口的截图：空闲（占位页 + 导入按钮）、导入中、导入失败；手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。
 * 基准图提交在 src/test/screenshots/；`verifyRoborazziDebug` 与基准图不一致时失败。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportScreenshotTest {
    private fun capture(name: String, dark: Boolean, state: ImportState) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) { ImportScreen(state = state, onPickPdf = {}, onIntent = {}) }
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
    }
}
