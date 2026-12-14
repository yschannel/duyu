package app.ferry.reader

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 渐隐模式底栏（t-18-fade-ui.md 第 5 节）：密度滑杆 5 档、冷启动提示、"累了"横幅与恢复、进程重建后找回。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FadeControlsUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val all = mutableListOf<ReaderIntent>()
    private val intents get() = all.filterNot { it is ReaderIntent.ViewportChanged || it is ReaderIntent.ScrollHandled }

    private var shown by mutableStateOf(ReaderState())

    private fun launch(state: ReaderState) {
        shown = state
        rule.setContent {
            FerryTheme(darkTheme = false) { ReaderScreen(state = shown, onIntent = { all += it }) }
        }
        rule.waitForIdle()
    }

    private fun fade(density: Density = Density.Auto, before: Density? = null, coldStart: Boolean = true) = ReaderState(
        loading = false,
        paragraphs = sampleParagraphs(6),
        mode = ReaderMode.FADE,
        density = density,
        densityBeforeTired = before,
        coldStart = coldStart
    )

    private fun slideTo(step: Int) {
        rule.onNodeWithTag(ReaderTags.DENSITY_SLIDER).performSemanticsAction(SemanticsActions.SetProgress) {
            it(step.toFloat())
        }
        rule.waitForIdle()
    }

    @Test
    fun `滑杆 5 档依次对应自动、L0、L1、L2、L3`() {
        launch(fade(Density.Manual(FadeLevel.L3_ORIGINAL)))
        slideTo(0)
        assertEquals(ReaderIntent.SetDensity(Density.Auto), intents.last())
        shown = fade(Density.Auto)
        rule.waitForIdle()
        for (level in FadeLevel.entries) {
            slideTo(level.ordinal + 1)
            assertEquals(ReaderIntent.SetDensity(Density.Manual(level)), intents.last())
        }
    }

    @Test
    fun `拖到当前这一档不发意图`() {
        launch(fade(Density.Manual(FadeLevel.L1_TERMS_KEPT)))
        slideTo(2)
        assertEquals(emptyList<ReaderIntent>(), intents)
    }

    @Test
    fun `冷启动提示只在自动档且冷启动时出现`() {
        launch(fade(Density.Auto, coldStart = true))
        rule.onNodeWithTag(ReaderTags.COLD_START_HINT).assertExists()
        for (state in listOf(
            fade(Density.Manual(FadeLevel.L2_GLOSSED)),
            fade(coldStart = false),
            fade(Density.Tired)
        )) {
            shown = state
            rule.waitForIdle()
            rule.onNodeWithTag(ReaderTags.COLD_START_HINT).assertDoesNotExist()
        }
    }

    @Test
    fun `按累了发出 Tired；累了时滑杆变灰、有横幅，点恢复渐隐或再点月亮都发 ResumeFade`() {
        launch(fade())
        rule.onNodeWithTag(ReaderTags.DENSITY_SLIDER).assertIsEnabled()
        rule.onNodeWithTag(ReaderTags.TIRED_BANNER).assertDoesNotExist()
        rule.onNodeWithTag(ReaderTags.TIRED_BUTTON).performClick()
        assertEquals(ReaderIntent.Tired, intents.last())

        shown = fade(Density.Tired, before = Density.Manual(FadeLevel.L2_GLOSSED))
        rule.waitForIdle()
        rule.onNodeWithTag(ReaderTags.DENSITY_SLIDER).assertIsNotEnabled()
        rule.onNodeWithTag(ReaderTags.TIRED_BANNER).assertExists()
        rule.onNodeWithTag(ReaderTags.RESUME_FADE).performClick()
        assertEquals(ReaderIntent.ResumeFade, intents.last())
        rule.onNodeWithTag(ReaderTags.TIRED_BUTTON).performClick()
        assertEquals(listOf(ReaderIntent.Tired, ReaderIntent.ResumeFade, ReaderIntent.ResumeFade), intents)
    }

    @Test
    fun `原文和对照模式没有底栏和横幅`() {
        for (mode in listOf(ReaderMode.ORIGINAL, ReaderMode.BILINGUAL)) {
            if (mode ==
                ReaderMode.ORIGINAL
            ) {
                launch(fade(Density.Tired).copy(mode = mode))
            } else {
                shown = shown.copy(mode = mode)
            }
            rule.waitForIdle()
            rule.onNodeWithTag(ReaderTags.DENSITY_SLIDER).assertDoesNotExist()
            rule.onNodeWithTag(ReaderTags.TIRED_BANNER).assertDoesNotExist()
        }
    }
}

/** 密度和累之前那一档跟模式一样，进程重建后从 Activity 保存状态里找回（ViewModel 是新的）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FadeDensityRestoreTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private lateinit var vm: ReaderViewModel

    private fun newViewModel() = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        FakeReaderSource(sampleParagraphs(20))
    )

    @Test
    fun `累了和累之前的 L2 在进程重建后找回，恢复渐隐回到 L2`() {
        restoration.setContent {
            vm = remember { newViewModel() }
            val state by vm.state.collectAsState()
            FerryTheme(darkTheme = false) {
                ReaderScreen(state = state, onIntent = vm::onIntent, listState = rememberLazyListState())
            }
        }
        rule.onNodeWithTag(ReaderTags.MODE_FADE).performClick()
        rule.onNodeWithTag(ReaderTags.DENSITY_SLIDER).performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        rule.onNodeWithTag(ReaderTags.TIRED_BUTTON).performClick()
        rule.waitForIdle()
        val before = vm

        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        assertNotSame(before, vm)
        assertEquals(Density.Tired, vm.state.value.density)
        rule.onNodeWithTag(ReaderTags.RESUME_FADE).performClick()
        rule.waitForIdle()
        assertEquals(Density.Manual(FadeLevel.L2_GLOSSED), vm.state.value.density)
    }
}
