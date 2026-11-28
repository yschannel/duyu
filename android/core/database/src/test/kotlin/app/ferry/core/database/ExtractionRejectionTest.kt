package app.ferry.core.database

import android.database.sqlite.SQLiteConstraintException
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.Authority
import app.ferry.core.model.ExtractedTerm
import app.ferry.core.model.TermBinding
import app.ferry.core.model.TermExtractionBatch
import app.ferry.core.model.TermOccurrence
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 整批拒绝：输入本身不合法（开事务前拒绝），要对照原文才能判断的（事务内拒绝），以及事务中途失败。
 * 被拒的一批不留下任何改动；之后同一个 FerryDatabase 实例上的合法写入照常成功。
 */
@RunWith(RobolectricTestRunner::class)
class ExtractionRejectionTest : ExtractionTestBase() {
    private val x = Fixtures.MATH_X

    private fun occ(segmentId: String, start: Int, end: Int, surface: String) =
        ExtractedTerm("t", listOf(TermOccurrence(segmentId, start, end, surface)), listOf(sense("译")), 0, 0.9f)

    private fun ExtractedTerm.withAuthority(a: Authority) = copy(senses = senses.map { it.copy(authority = a) })

    /** 段落原文 "𝑥 heap"：UTF-16 长度 7，码点只有 6 个。 */
    private fun mathSegment() = exec("UPDATE segment SET text = '$x heap' WHERE id = '${ids[0]}'")

    @Test
    fun offsetsAreCheckedInUtf16CodeUnitsAgainstTheSegmentText() = runTest {
        mathSegment()
        val accepted = listOf(
            occ(ids[0], 3, 7, "heap"), // end == text.length：按码点计数会误判越界
            occ(ids[0], 0, 2, x) // 补充平面字符占 2 个码元
        )
        for ((i, t) in accepted.withIndex()) {
            exec("UPDATE segment SET termsExtractedAt = NULL")
            exec("DELETE FROM term_binding")
            writer.submit(batch(listOf(ids[0]), t.copy(lemma = "t$i")))
            val o = t.occurrences.single()
            assertEquals(listOf(o.start to o.end), bindings(ids[0]).map { it.start to it.end })
        }
    }

    @Test
    fun invalidBatchesAreRejectedWholeAndLeaveNothing() = runTest {
        mathSegment()
        val good = heap(ids[1])
        val bad = listOf<Pair<String, TermExtractionBatch>>(
            "end 超出原文一个码元" to batch(ids.take(2), good, occ(ids[0], 3, 8, "heap")),
            "surface 与原文不符" to batch(ids.take(2), good, occ(ids[0], 3, 7, "heaps")),
            "start 为负" to batch(ids.take(2), good, occ(ids[0], -1, 3, "x")),
            "空区间" to batch(ids.take(2), good, occ(ids[0], 3, 3, "")),
            "段落不在本批" to batch(listOf(ids[1]), good, occ(ids[0], 3, 7, "heap")),
            "段落不存在" to batch(listOf(ids[1], "nope"), good),
            "段落属于别的课" to batch(ids.take(2), good).copy(courseId = Fixtures.otherCourse.id),
            "同一位置出现两次" to batch(ids.take(2), good, heap(ids[1]).named("heap two")),
            "chosen_sense_index 越界" to batch(ids.take(2), good.copy(chosenSenseIndex = 2)),
            "没有义项" to batch(ids.take(2), good.copy(senses = emptyList(), chosenSenseIndex = 0)),
            "义项唯一键重复" to batch(ids.take(2), heap(ids[1], senses = listOf("二叉堆", "二叉堆"))),
            "置信度大于 1" to batch(ids.take(2), good.copy(confidence = 1.5f)),
            "置信度 NaN" to batch(ids.take(2), good.copy(confidence = Float.NaN)),
            "lemma 为空白" to batch(ids.take(2), good.copy(lemma = " ${Char(0xA0)} ")),
            // backend-api.md 第 2 节：抽取只给 STANDARD（种子词库）或 MODEL；PERSONAL 只由用户纠错产生
            "义项 authority 为 PERSONAL" to batch(ids.take(2), good.withAuthority(Authority.PERSONAL)),
            "义项 authority 为 COURSE" to batch(ids.take(2), good.withAuthority(Authority.COURSE))
        )
        val before = snapshot()
        for ((name, b) in bad) {
            try {
                writer.submit(b)
                fail("$name: expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                assertEquals(name, before, snapshot())
            }
        }
        // 同一实例上的合法写入照常成功
        assertEquals(ExtractionResult(ids.take(2), emptyList()), writer.submit(batch(ids.take(2), good)))
    }

    /** 事务中途撞主键：前面已经写进去的术语、义项、绑定和 termsExtractedAt 全部回滚。 */
    @Test
    fun failureMidTransactionRollsBackTheWholeBatch() = runTest {
        writer.submit(batch(listOf(ids[0]), heap(ids[0])))
        val t = term()!!
        // 段落 3 尚未抽取，却已有一个 [2, 13) 的绑定（损坏的数据）：第二批写到它时撞主键
        db.writeTransaction {
            db.termBindingDao().insertAll(listOf(TermBinding(ids[3], t.id, t.chosenSenseId, 2, 13, 0.5f).toEntity()))
        }
        val before = snapshot()
        val b = batch(ids.drop(1), heap(ids[1], ids[2]).named("fresh term"), heap(ids[3]))
        try {
            writer.submit(b)
            fail("expected SQLiteConstraintException")
        } catch (expected: SQLiteConstraintException) {
            assertEquals(before, snapshot())
        }
        exec("DELETE FROM term_binding WHERE segmentId = '${ids[3]}'")
        assertEquals(ExtractionResult(ids.drop(1), emptyList()), writer.submit(b))
    }

    /**
     * issue #30 评论第 3 条：抽取写入自己的路径被提交前的 foreign_key_check 拒绝后，什么都不留下，
     * 同一实例上的下一次合法写入成功。悬空的 chosenSenseId 只能在关掉外键时种进去（模拟损坏的数据）。
     */
    @Test
    fun deferredForeignKeyRejectionLeavesNothingAndTheInstanceStaysUsable() = runTest {
        exec("PRAGMA foreign_keys = OFF")
        exec("INSERT INTO term VALUES ('t-bad', '${course.id}', 'binary heap', 'binary heap', '[]', 'missing')")
        exec("PRAGMA foreign_keys = ON")
        val before = snapshot()
        val b = batch(ids.take(2), heap(ids[0], ids[1]))
        try {
            writer.submit(b)
            fail("expected SQLiteConstraintException")
        } catch (expected: SQLiteConstraintException) {
            assertEquals(before, snapshot())
        }
        exec("INSERT INTO sense VALUES ('missing', 't-bad', 'ds', '修好的义项', 'g', 'COURSE')")
        assertEquals(ExtractionResult(ids.take(2), emptyList()), writer.submit(b))
        assertEquals(listOf("missing", "missing"), ids.take(2).map { bindings(it).single().senseId })
    }
}
