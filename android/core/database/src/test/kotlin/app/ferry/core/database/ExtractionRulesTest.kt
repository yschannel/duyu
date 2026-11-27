package app.ferry.core.database

import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.model.BindingChange
import app.ferry.core.model.Correction
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** data-model.md 第 1 节"新绑定的 confidence"与第 5 节第 8 步的纯规则（不碰数据库）。 */
class ExtractionRulesTest {
    private fun chain(vararg hops: Pair<String, String>) = hops.mapIndexed { i, (from, to) ->
        Correction("r$i", "c", "t", from, to, emptyList(), createdAt = 0, seq = i.toLong(), undone = false)
    }

    private data class ConfidenceCase(
        val name: String,
        val chain: List<Correction>,
        val current: String,
        val model: String,
        val modelConfidence: Float,
        val expected: Float
    )

    @Test
    fun newBindingConfidenceTakesTheFirstRuleThatHolds() {
        val cases = listOf(
            ConfidenceCase("情况 2：模型与本课一致", emptyList(), "s0", "s0", 0.93f, 0.93f),
            ConfidenceCase("情况 3：模型与本课不一致", emptyList(), "s0", "s1", 0.93f, 0f),
            ConfidenceCase("情况 1：纠错选定，模型也选它但分数低", chain("s0" to "s1"), "s1", "s1", 0.4f, 1f),
            ConfidenceCase("情况 1：纠错选定，模型选了别的", chain("s0" to "s1"), "s1", "s0", 0.9f, 1f),
            ConfidenceCase("情况 1：链回到起点", chain("s0" to "s1", "s1" to "s0"), "s0", "s0", 0.4f, 1f)
        )
        for (c in cases) {
            assertEquals(c.name, c.expected, newBindingConfidence(c.chain, c.current, c.model, c.modelConfidence), 0f)
        }
    }

    private data class LateCase(
        val name: String,
        val chain: List<Correction>,
        val model: String,
        val modelConfidence: Float,
        // 每个 Ci 追加的 (before, after, beforeConfidence, afterConfidence)
        val expected: List<BindingChange>
    )

    private val binding = TermBindingEntity("seg", "t", "s-any", start = 3, end = 7, confidence = 0.5f)

    private fun change(before: String, after: String, beforeConfidence: Float) =
        BindingChange("seg", 3, 7, before, after, beforeConfidence, 1f)

    /** data-model.md 第 5 节 T-20 用例里的三条迟到绑定链，加上模型选了链外义项的情况。 */
    @Test
    fun lateBindingChangesFollowTheChain() {
        val cases = listOf(
            LateCase(
                "s0→s1→s2，模型选 s0",
                chain("s0" to "s1", "s1" to "s2"),
                "s0",
                0.9f,
                listOf(change("s0", "s1", 0.9f), change("s1", "s2", 1f))
            ),
            LateCase(
                "s0→s1→s2，模型选 s9",
                chain("s0" to "s1", "s1" to "s2"),
                "s9",
                0.9f,
                listOf(change("s0", "s1", 0f), change("s1", "s2", 1f))
            ),
            LateCase("s0→s1，模型选 s1", chain("s0" to "s1"), "s1", 0.4f, listOf(change("s0", "s1", 0f))),
            LateCase(
                "s0→s1→s0，模型选 s0",
                chain("s0" to "s1", "s1" to "s0"),
                "s0",
                0.4f,
                listOf(change("s0", "s1", 0.4f), change("s1", "s0", 1f))
            ),
            LateCase("没有纠错", emptyList(), "s0", 0.9f, emptyList())
        )
        for (c in cases) {
            assertEquals(c.name, c.expected, lateBindingChanges(c.chain, binding, c.model, c.modelConfidence))
        }
    }

    @Test
    fun inconsistentChainIsRejected() {
        val cases = listOf(
            "断链" to (chain("s0" to "s1", "s2" to "s3") to "s3"),
            "末端不是当前义项" to (chain("s0" to "s1") to "s0"),
            "含已撤销的纠错" to (chain("s0" to "s1").map { it.copy(undone = true) } to "s1")
        )
        for ((name, input) in cases) {
            try {
                requireConsistentChain(input.first, input.second)
                fail("$name: expected IllegalStateException")
            } catch (expected: IllegalStateException) {
                // 预期
            }
        }
        requireConsistentChain(emptyList(), "s0")
        requireConsistentChain(chain("s0" to "s1", "s1" to "s0"), "s0")
    }
}
