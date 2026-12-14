package app.ferry.reader

import androidx.lifecycle.SavedStateHandle
import app.ferry.core.domain.fade.Density
import app.ferry.core.domain.fade.FadeLevel
import app.ferry.core.model.SegmentRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 密度滑杆、"今天累了"与恢复（t-18-fade-ui.md 第 5 节），以及密度跨进程的交还（第 7 节第 4 条，本人 12/14 定：
 * 照模式的做法存 Activity 保存状态，不读 SavedStateHandle，启动 extras 设不了密度）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderDensityTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun paragraph(id: String, role: SegmentRole = SegmentRole.BODY, unmastered: Int? = 0) = ReaderParagraph(
        segmentId = id,
        text = "A heap is a tree.",
        role = role,
        translation = if (unmastered == null) ParagraphTranslation.Analyzing else ParagraphTranslation.Pending,
        unmasteredTerms = unmastered
    )

    private val paragraphs = listOf(
        paragraph("body"),
        paragraph("def", SegmentRole.DEFINITION),
        paragraph("thm", SegmentRole.THEOREM),
        paragraph("pending", unmastered = null)
    )

    private fun viewModel(extras: Map<String, Any?> = emptyMap()) = ReaderViewModel(
        SavedStateHandle(mapOf(ReaderViewModel.ARG_DOC_ID to "doc") + extras),
        FakeReaderSource(paragraphs)
    )

    private fun ReaderViewModel.levels() = state.value.paragraphs.associate { it.segmentId to it.fadeLevel }

    @Test
    fun `手动档下定义、定理段也按所选层级显示`() {
        val vm = viewModel()
        for (level in FadeLevel.entries) {
            vm.onIntent(ReaderIntent.SetDensity(Density.Manual(level)))
            assertEquals(mapOf("body" to level, "def" to level, "thm" to level, "pending" to null), vm.levels())
        }
    }

    @Test
    fun `自动档且本课阅读次数少于 3 时状态标出冷启动（滑杆下方提示）`() {
        val vm = viewModel()
        assertEquals(Density.Auto, vm.state.value.density)
        assertTrue(vm.state.value.coldStart)
    }

    @Test
    fun `累了：所有段落 L0，恢复渐隐回到之前那一档`() {
        val before = listOf(Density.Auto) + FadeLevel.entries.map { Density.Manual(it) }
        for (density in before) {
            val vm = viewModel()
            vm.onIntent(ReaderIntent.SetDensity(density))
            vm.onIntent(ReaderIntent.Tired)
            assertEquals(Density.Tired, vm.state.value.density)
            assertTrue(vm.levels().filterKeys { it != "pending" }.values.all { it == FadeLevel.L0_FULL })
            vm.onIntent(ReaderIntent.ResumeFade)
            assertEquals("累之前是 $density", density, vm.state.value.density)
            assertNull(vm.state.value.densityBeforeTired)
        }
    }

    @Test
    fun `连按两次累了仍恢复到第一次之前那一档；没累时恢复什么也不做`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L2_GLOSSED)))
        vm.onIntent(ReaderIntent.ResumeFade)
        assertEquals(Density.Manual(FadeLevel.L2_GLOSSED), vm.state.value.density)
        vm.onIntent(ReaderIntent.Tired)
        vm.onIntent(ReaderIntent.Tired)
        vm.onIntent(ReaderIntent.ResumeFade)
        assertEquals(Density.Manual(FadeLevel.L2_GLOSSED), vm.state.value.density)
    }

    @Test
    fun `累了期间滑杆发来的档位被忽略`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L3_ORIGINAL)))
        vm.onIntent(ReaderIntent.Tired)
        vm.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L1_TERMS_KEPT)))
        assertEquals(Density.Tired, vm.state.value.density)
        vm.onIntent(ReaderIntent.ResumeFade)
        assertEquals(Density.Manual(FadeLevel.L3_ORIGINAL), vm.state.value.density)
    }

    @Test
    fun `进程重建交还的密度和累之前的档位只对还没选过密度的 ViewModel 生效`() {
        val fresh = viewModel()
        fresh.onIntent(ReaderIntent.RestoreDensity(Density.Tired, Density.Manual(FadeLevel.L2_GLOSSED)))
        assertEquals(Density.Tired, fresh.state.value.density)
        fresh.onIntent(ReaderIntent.ResumeFade)
        assertEquals(Density.Manual(FadeLevel.L2_GLOSSED), fresh.state.value.density)

        val chosen = viewModel()
        chosen.onIntent(ReaderIntent.SetDensity(Density.Manual(FadeLevel.L1_TERMS_KEPT)))
        chosen.onIntent(ReaderIntent.RestoreDensity(Density.Manual(FadeLevel.L3_ORIGINAL), null))
        assertEquals(Density.Manual(FadeLevel.L1_TERMS_KEPT), chosen.state.value.density)
    }

    @Test
    fun `交还的是累了但没有之前那一档时，恢复回到自动`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.RestoreDensity(Density.Tired, null))
        vm.onIntent(ReaderIntent.ResumeFade)
        assertEquals(Density.Auto, vm.state.value.density)
    }

    @Test
    fun `交还的不是累了时，之前那一档被丢掉`() {
        val vm = viewModel()
        vm.onIntent(ReaderIntent.RestoreDensity(Density.Manual(FadeLevel.L2_GLOSSED), Density.Auto))
        assertNull(vm.state.value.densityBeforeTired)
    }

    /** T-16b 的教训：SavedStateHandle 会混入 exported MainActivity 启动 Intent 的 extras，密度不能从那里来。 */
    @Test
    fun `启动 extras 里放密度相关的键也设不了密度，重新打开文档回到自动`() {
        val forged = mapOf(
            "density" to "L3_ORIGINAL",
            "densityBeforeTired" to "L3_ORIGINAL",
            "app.ferry.reader.density" to "tired,L3_ORIGINAL",
            "mode" to "FADE"
        )
        val vm = viewModel(forged)
        assertEquals(Density.Auto, vm.state.value.density)
        assertNull(vm.state.value.densityBeforeTired)
        assertEquals(ReaderMode.ORIGINAL, vm.state.value.mode)
    }

    @Test
    fun `保存的密度编码来回不变，认不出的值交还不了`() {
        val all = listOf(Density.Auto, Density.Tired) + FadeLevel.entries.map { Density.Manual(it) }
        for (density in all) assertEquals(density, decodeDensity(encodeDensity(density)))
        for (bad in listOf("", "L4", "manual", "l3_original", "Auto")) assertNull(bad, decodeDensity(bad))
    }
}
