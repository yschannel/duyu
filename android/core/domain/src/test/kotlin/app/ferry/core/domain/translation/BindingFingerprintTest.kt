package app.ferry.core.domain.translation

import app.ferry.core.model.TermBinding
import org.junit.Assert.assertEquals
import org.junit.Test

class BindingFingerprintTest {
    private data class Case(val name: String, val bindings: List<TermBinding>, val expected: String)

    private fun b(start: Int, end: Int, term: String, sense: String, confidence: Float) =
        TermBinding("seg", term, sense, start, end, confidence)

    // data-model.md 第 3 节：按 start 排序后拼接 "$start-$end:$termId=$senseId:$band"，取 SHA-256 十六进制前 16 位。
    // 期望值由 Python hashlib 对拼接串独立算出（UTF-8），不从实现里抄
    private val cases = listOf(
        // 已抽取、确实没有术语：空绑定集合也有确定的指纹
        Case("空集合", emptyList(), "e3b0c44298fc1c14"),
        Case("高置信度", listOf(b(0, 11, "t1", "s1", 0.9f)), "4f817c6f5cc6e80a"),
        Case("低置信度", listOf(b(0, 11, "t1", "s1", 0.3f)), "5bc60fd124926160"),
        // 阈值本身不算低：confidence < 0.6 才是 L
        Case("恰好等于阈值", listOf(b(0, 11, "t1", "s1", 0.6f)), "4f817c6f5cc6e80a"),
        Case("刚低于阈值", listOf(b(0, 11, "t1", "s1", 0.59f)), "5bc60fd124926160"),
        // 阈值同侧的小幅变化不改指纹
        Case("同侧变化", listOf(b(0, 11, "t1", "s1", 0.61f)), "4f817c6f5cc6e80a"),
        // 输入顺序无关：按 start 排序
        Case(
            "乱序输入",
            listOf(b(15, 19, "t2", "s2", 0.1f), b(0, 11, "t1", "s1", 1f)),
            "8683bd348e1ab3bf"
        ),
        // start 相同时按 end 排，与 TermBindingDao.getBySegment 的 ORDER BY 一致
        Case(
            "同起点按终点",
            listOf(b(0, 15, "t3", "s3", 1f), b(0, 11, "t1", "s1", 1f)),
            "69357bb301c6b3d4"
        ),
        Case("非 ASCII 按 UTF-8", listOf(b(3, 7, "术语", "义项", 0.8f)), "37fc79d0a5763d1a")
    )

    @Test
    fun matchesContractFormula() {
        for (c in cases) assertEquals(c.name, c.expected, bindingFingerprint(c.bindings))
    }

    @Test
    fun changesWhenSenseOrPositionChanges() {
        val base = bindingFingerprint(listOf(b(0, 11, "t1", "s1", 0.9f)))
        val variants = listOf(
            b(0, 11, "t1", "s2", 0.9f),
            b(1, 11, "t1", "s1", 0.9f),
            b(0, 12, "t1", "s1", 0.9f),
            b(0, 11, "t2", "s1", 0.9f)
        )
        for (v in variants) assert(bindingFingerprint(listOf(v)) != base) { "未随 $v 改变" }
    }
}
