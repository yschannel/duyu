package app.ferry.core.database

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 新绑定的 confidence（data-model.md 第 1 节三种情况）与迟到绑定并入快照（第 5 节第 8 步，ADR-0003 D9、D10）。
 * 每行：第一批在段落 0 建出术语（二叉堆、0.8）→ 按 [Case.corrections] 依次纠错 → 第二批给段落 1 写迟到绑定，
 * 然后用测试替身逐次撤销，检查段落 1 每一步的 (义项, 置信度)。撤销本身的端到端用例属于 T-20。
 */
@RunWith(RobolectricTestRunner::class)
class ExtractionConfidenceTest : ExtractionTestBase() {
    private data class Case(
        val name: String,
        val corrections: List<String>,
        val pick: String,
        val confidence: Float,
        val written: Pair<String, Float>,
        val afterEachUndo: List<Pair<String, Float>>,
        val undoBeforeBatch: Boolean = false
    )

    private val cases = listOf(
        Case("情况 2：无纠错，模型与本课一致", emptyList(), "二叉堆", 0.6f, "二叉堆" to 0.6f, emptyList()),
        Case("情况 3：无纠错，模型选了别的义项", emptyList(), "二元堆", 0.95f, "二叉堆" to 0f, emptyList()),
        Case(
            "s0→s1→s2，模型选 s0",
            listOf("堆一", "堆二"),
            "二叉堆",
            0.9f,
            "堆二" to 1f,
            listOf("堆一" to 1f, "二叉堆" to 0.9f)
        ),
        Case(
            "s0→s1→s2，模型选了链外义项",
            listOf("堆一", "堆二"),
            "二元堆",
            0.9f,
            "堆二" to 1f,
            listOf("堆一" to 1f, "二叉堆" to 0f)
        ),
        Case("情况 1：s0→s1，模型也选 s1 但只有 0.4", listOf("堆一"), "堆一", 0.4f, "堆一" to 1f, listOf("二叉堆" to 0f)),
        Case(
            "链回到起点 s0→s1→s0，模型选 s0、0.4",
            listOf("堆一", "二叉堆"),
            "二叉堆",
            0.4f,
            "二叉堆" to 1f,
            listOf("堆一" to 1f, "二叉堆" to 0.4f)
        ),
        Case("已撤销的纠错不追加", listOf("堆一"), "二叉堆", 0.7f, "二叉堆" to 0.7f, emptyList(), undoBeforeBatch = true)
    )

    @Test
    fun lateBindingsAreWrittenAndRestoredStepByStep() = cases.forEach { c ->
        // 每行一个新库
        closeDb()
        openDb()
        setUpExtraction()
        runTest { runCase(c) }
    }

    private suspend fun runCase(c: Case) {
        writer.submit(batch(listOf(ids[0]), heap(ids[0], confidence = 0.8f)))
        val chain = c.corrections.mapIndexed { i, to -> correct(to, seq = i + 1L) }
        if (c.undoBeforeBatch) chain.reversed().forEach { undo(it) }
        val undoneBefore = chain.map { correction(it) }
        val active = if (c.undoBeforeBatch) emptyList() else chain

        val senses = listOf("二叉堆", "二元堆", c.pick).distinct()
        writer.submit(batch(listOf(ids[1]), heap(ids[1], chosen = c.pick, confidence = c.confidence, senses = senses)))

        assertEquals(c.name, c.written, state(ids[1]))
        assertEquals(c.name, term()!!.chosenSenseId, bindings(ids[1]).single().senseId)
        if (c.undoBeforeBatch) assertEquals(c.name, undoneBefore, chain.map { correction(it) })
        // 每条未撤销的纠错恰好追加一条段落 1 的记录
        for (id in active) assertEquals(c.name, 1, correction(id).changes.count { it.segmentId == ids[1] })

        val steps = active.reversed().map { id ->
            undo(id)
            state(ids[1])
        }
        assertEquals(c.name, c.afterEachUndo, steps)
        // 撤销到底后，迟到的绑定和纠错前就入库的段落 0 一样回到初始义项
        assertEquals(c.name, "二叉堆" to 0.8f, state(ids[0]))
    }

    private suspend fun state(segmentId: String): Pair<String, Float> {
        val b = bindings(segmentId).single()
        return term()!!.senses.single { it.id == b.senseId }.translation to b.confidence
    }
}
