package app.ferry.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.ferry.core.designsystem.AiLabel
import app.ferry.importer.AnalysisFailure
import app.ferry.ui.theme.FerryTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 阅读页原文 / 对照两种模式、AiLabel 的截图：手机竖屏，浅色 / 深色各一张（android/AGENTS.md）。
 * 基准图提交在 src/test/screenshots/；`verifyRoborazziDebug` 与基准图不一致时失败。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderScreenshotTest {
    private fun state(mode: ReaderMode) = ReaderState(
        loading = false,
        title = "Chapter 6 · Heapsort",
        paragraphs = sampleParagraphs(6),
        mode = mode,
        anchorSegmentId = "s0"
    )

    private fun capture(name: String, dark: Boolean, mode: ReaderMode) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) { ReaderScreen(state = state(mode), onIntent = {}) }
        }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun originalPhoneLight() = capture("reader_original_phone_light", dark = false, mode = ReaderMode.ORIGINAL)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun originalPhoneDark() = capture("reader_original_phone_dark", dark = true, mode = ReaderMode.ORIGINAL)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun bilingualPhoneLight() = capture("reader_bilingual_phone_light", dark = false, mode = ReaderMode.BILINGUAL)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun bilingualPhoneDark() = capture("reader_bilingual_phone_dark", dark = true, mode = ReaderMode.BILINGUAL)

    private fun captureAnalysis(name: String, dark: Boolean, status: AnalysisStatus) =
        captureRoboImage("src/test/screenshots/$name.png") {
            FerryTheme(darkTheme = dark) {
                ReaderScreen(state = state(ReaderMode.BILINGUAL).copy(analysis = status), onIntent = {})
            }
        }

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun analysisRunningPhoneLight() =
        captureAnalysis("reader_analysis_running_phone_light", dark = false, AnalysisStatus.Running(1, 3))

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun analysisRunningPhoneDark() =
        captureAnalysis("reader_analysis_running_phone_dark", dark = true, AnalysisStatus.Running(1, 3))

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun analysisFailedPhoneLight() = captureAnalysis(
        "reader_analysis_failed_phone_light",
        dark = false,
        AnalysisStatus.Failed(AnalysisFailure.OFFLINE)
    )

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun analysisFailedPhoneDark() = captureAnalysis(
        "reader_analysis_failed_phone_dark",
        dark = true,
        AnalysisStatus.Failed(AnalysisFailure.OFFLINE)
    )

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun analysisSlowPhoneLight() = captureAnalysis(
        "reader_analysis_slow_phone_light",
        dark = false,
        AnalysisStatus.Running(1, 3, slow = true)
    )

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun analysisSlowPhoneDark() =
        captureAnalysis("reader_analysis_slow_phone_dark", dark = true, AnalysisStatus.Running(1, 3, slow = true))

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun analysisCancelledPhoneLight() =
        captureAnalysis("reader_analysis_cancelled_phone_light", dark = false, AnalysisStatus.Cancelled)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun analysisCancelledPhoneDark() =
        captureAnalysis("reader_analysis_cancelled_phone_dark", dark = true, AnalysisStatus.Cancelled)

    @Test
    @Config(qualifiers = PHONE_LIGHT)
    fun aiLabelLight() = captureAiLabel("ai_label_light", dark = false)

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun aiLabelDark() = captureAiLabel("ai_label_dark", dark = true)

    private fun captureAiLabel(name: String, dark: Boolean) = captureRoboImage("src/test/screenshots/$name.png") {
        FerryTheme(darkTheme = dark) {
            Surface {
                Column {
                    AiLabel(modelId = "deepseek-chat", promptVersion = "translate.v1") {
                        Text("二叉堆是满足堆性质的完全二叉树。")
                    }
                    AiLabel(modelId = "deepseek-chat", promptVersion = "translate.v1", suspectCount = 2) {
                        Text("最坏情况下需要 O(n log n) 次比较。")
                    }
                }
            }
        }
    }

    private companion object {
        const val PHONE_LIGHT = "w411dp-h914dp-port-notnight-xxhdpi"
        const val PHONE_DARK = "w411dp-h914dp-port-night-xxhdpi"
    }
}
