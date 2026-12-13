package app.ferry.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.SavedStateHandle
import app.ferry.ui.theme.FerryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 原文 / 对照 / 渐隐三种模式之间切换，视口顶部仍是同一段落；以及 T-11 转入的用例：快速连切、文末切换、
 * 切换→滚动→重建（ViewModel 还在）、对照模式下进程重建（ViewModel 重新创建），滚动请求用过就消费掉。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp-port-notnight-xxhdpi")
class FadeScrollTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private lateinit var listState: LazyListState
    private lateinit var vm: ReaderViewModel

    private fun newViewModel(count: Int) = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc")),
        FakeReaderSource(sampleParagraphs(count))
    )

    /** [vmSurvives] = false 时 ViewModel 建在组合里，重建组合（模拟进程重建）会得到一个新的 ViewModel。 */
    private fun launch(count: Int = 300, vmSurvives: Boolean = true) {
        val kept = if (vmSurvives) newViewModel(count) else null
        restoration.setContent {
            vm = kept ?: remember { newViewModel(count) }
            val state by vm.state.collectAsState()
            listState = rememberLazyListState()
            FerryTheme(darkTheme = false) {
                ReaderScreen(state = state, onIntent = vm::onIntent, listState = listState)
            }
        }
        rule.waitForIdle()
    }

    private fun topKey(): String = rule.runOnIdle { "s${listState.firstVisibleItemIndex}" }

    private fun scrollTo(index: Int) {
        rule.onNodeWithTag(ReaderTags.LIST).performScrollToIndex(index)
        rule.waitForIdle()
    }

    private fun switchTo(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    @Test
    fun topParagraphSurvivesEveryPairOfModes() {
        launch()
        scrollTo(120)
        val tags = listOf(
            ReaderTags.MODE_FADE,
            ReaderTags.MODE_BILINGUAL,
            ReaderTags.MODE_FADE,
            ReaderTags.MODE_ORIGINAL,
            ReaderTags.MODE_BILINGUAL,
            ReaderTags.MODE_ORIGINAL
        )
        for (tag in tags) {
            switchTo(tag)
            assertEquals("切到 $tag 后", "s120", topKey())
        }
    }

    @Test
    fun fadeModeChangesParagraphHeights() {
        launch()
        scrollTo(60)
        val original = rule.runOnIdle { listState.layoutInfo.visibleItemsInfo.first().size }
        switchTo(ReaderTags.MODE_FADE)
        val fade = rule.runOnIdle { listState.layoutInfo.visibleItemsInfo.first().size }
        assertTrue("s60 有译文，渐隐（冷启动 L1）显示译文，高度应和原文不同：$original / $fade", original != fade)
    }

    /** 同一帧里连发四次切换：只有最后一次的模式生效，顶部段落不变，滚动请求处理完被消费掉。 */
    @Test
    fun rapidSwitchesInOneFrameKeepTheTopParagraph() {
        launch()
        scrollTo(90)
        rule.runOnIdle {
            vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
            vm.onIntent(ReaderIntent.SetMode(ReaderMode.BILINGUAL))
            vm.onIntent(ReaderIntent.SetMode(ReaderMode.ORIGINAL))
            vm.onIntent(ReaderIntent.SetMode(ReaderMode.FADE))
        }
        rule.waitForIdle()
        assertEquals(ReaderMode.FADE, vm.state.value.mode)
        assertEquals("s90", topKey())
        assertNull(vm.state.value.scrollRequest)
    }

    /**
     * 文末：最后几段放不到视口顶部（scrollToItem 会停在能滚到的最底处）。来回切换后锚点不能往前漂：
     * 回到原文模式时顶部仍是一开始的那段。
     */
    @Test
    fun switchingAtTheEndDoesNotDriftTheAnchor() {
        launch(count = 60)
        scrollTo(59)
        // 锚点按"露出超过一行的第一段"算（topParagraphIndex），可能比 firstVisibleItemIndex 晚一段，两者分开比
        val anchor = vm.state.value.anchorSegmentId
        val top = topKey()
        assertTrue("测试前提：文末最后一段到不了顶部，实际锚点 $anchor", anchor != "s59")
        for (tag in listOf(ReaderTags.MODE_FADE, ReaderTags.MODE_ORIGINAL, ReaderTags.MODE_BILINGUAL)) {
            switchTo(tag)
            assertEquals("切到 $tag 后锚点", anchor, vm.state.value.anchorSegmentId)
        }
        switchTo(ReaderTags.MODE_ORIGINAL)
        assertEquals(anchor, vm.state.value.anchorSegmentId)
        assertEquals(top, topKey())
    }

    /**
     * ViewModel 还在（如旋转屏幕）：切换产生的滚动请求如果没被消费，重建组合时会再执行一次，
     * 把读者拉回切换时的锚点。
     */
    @Test
    fun switchThenScrollThenRecreateStaysWhereTheReaderScrolled() {
        launch()
        scrollTo(50)
        switchTo(ReaderTags.MODE_BILINGUAL)
        assertNull("滚动请求处理后应被消费", vm.state.value.scrollRequest)
        scrollTo(150)
        val before = vm

        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        assertEquals(before, vm)
        assertEquals("s150", topKey())
        assertEquals(ReaderMode.BILINGUAL, vm.state.value.mode)
    }

    /** 进程重建：ViewModel 是新的，模式从 Activity 的保存状态里找回，位置由列表状态找回。 */
    @Test
    fun bilingualModeAndPositionSurviveProcessRecreation() {
        launch(vmSurvives = false)
        switchTo(ReaderTags.MODE_BILINGUAL)
        scrollTo(80)
        val before = vm

        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        assertNotSame(before, vm)
        assertEquals(ReaderMode.BILINGUAL, vm.state.value.mode)
        assertEquals("s80", topKey())
        assertEquals("s80", vm.state.value.anchorSegmentId)
    }

    /** 进程重建后，如果读者在新进程里已经自己选过模式，保存的旧模式不能覆盖它。 */
    @Test
    fun restoredModeDoesNotOverrideAChoiceMadeInTheNewViewModel() {
        launch(vmSurvives = false)
        switchTo(ReaderTags.MODE_FADE)
        rule.runOnIdle {
            vm.onIntent(ReaderIntent.SetMode(ReaderMode.ORIGINAL))
            vm.onIntent(ReaderIntent.RestoreMode(ReaderMode.BILINGUAL))
        }
        assertEquals(ReaderMode.ORIGINAL, vm.state.value.mode)
    }
}
