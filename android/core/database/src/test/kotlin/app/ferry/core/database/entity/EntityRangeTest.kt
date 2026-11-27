package app.ferry.core.database.entity

import app.ferry.core.database.Fixtures
import app.ferry.core.database.mapping.JsonColumns
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.BindingChange
import app.ferry.core.model.SuspectFlag
import app.ferry.core.model.SuspectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * 只看单个值就能判断的整数约束（Codex 第 4 轮，本人按推荐确认）：放在实体 / JSON DTO 的 init，
 * 构造即检查。要对照段落原文的约束（偏移不超过原文长度）由 T-05b 的写入类负责。
 */
class EntityRangeTest {
    private fun assertRejected(case: String, build: () -> Any) {
        try {
            build()
            fail("$case: expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // 预期：构造即失败
        }
    }

    /** UTF-16、左闭右开（data-model.md 第 1 节）；术语不可能对应空区间。 */
    @Test
    fun bindingRangeMustBeNonEmptyAndNonNegative() {
        val bad = listOf(-1 to 1, 2 to 1, 1 to 1, -2 to -1)
        for ((s, e) in bad) {
            assertRejected("binding ($s,$e)") { TermBindingEntity("g", "t", "k", s, e, 0.5f) }
            assertRejected("change ($s,$e)") {
                JsonColumns.encodeChanges(listOf(BindingChange("g", s, e, "a", "b", 0f, 1f)))
            }
        }
        assertEquals(1, TermBindingEntity("g", "t", "k", 0, 1, 0.5f).end)
    }

    /** CorrectionDao 能直接收原始 changesJson：实体构造时先解码一遍，坏数据写不进去，以后也就不会读不出来。 */
    @Test
    fun correctionChangesJsonIsValidatedOnConstruction() {
        val ok = Fixtures.correction.toEntity()
        val bad = listOf(
            ok.changesJson.replace("\"beforeConfidence\":0.875", "\"beforeConfidence\":1.5"),
            ok.changesJson.replace("\"start\":2", "\"start\":20"),
            "not json",
            "[{\"segmentId\":\"g\"}]"
        )
        for (json in bad) {
            try {
                ok.copy(changesJson = json)
                fail("changesJson=$json: expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                // 预期：SerializationException 也是 IllegalArgumentException
            }
        }
        assertEquals(ok, ok.copy())
    }

    @Test
    fun documentMetadataMustBeValid() {
        val doc = Fixtures.document.toEntity()
        assertRejected("parserVersion 0") { doc.copy(parserVersion = 0) }
        assertRejected("parserVersion -1") { doc.copy(parserVersion = -1) }
        assertRejected("pageCount -1") { doc.copy(pageCount = -1) }
        assertEquals(1, doc.copy(parserVersion = 1, pageCount = 0).parserVersion)
    }

    /** 基数（从 0 还是 1 开始）由人写进契约；这里只要求不为负。 */
    @Test
    fun countersMustBeNonNegative() {
        val segment = Fixtures.segments[0].toEntity()
        assertRejected("order -1") { segment.copy(order = -1) }
        assertRejected("page -1") { segment.copy(page = -1) }
        assertRejected("glossaryVersion -1") { Fixtures.course.toEntity().copy(glossaryVersion = -1) }
        assertRejected("dwellMs -1") { Fixtures.readingDay.toEntity().copy(dwellMs = -1) }
        assertEquals(0, segment.copy(order = 0, page = 0).order)
        assertEquals(0L, Fixtures.readingDay.toEntity().copy(dwellMs = 0).dwellMs)
    }

    /** 疑点的译文偏移：两个都为空，或两个都有值（本人确认）。空区间的含义留给 T-21。 */
    @Test
    fun flagTargetIsAllOrNothing() {
        val partial = listOf(
            SuspectFlag(SuspectKind.NUMBER, 0, 1, 2, null, "d", emptyList()),
            SuspectFlag(SuspectKind.NUMBER, 0, 1, null, 3, "d", emptyList())
        )
        for (flag in partial) assertRejected("flag $flag") { JsonColumns.encodeFlags(listOf(flag)) }
        val stored = """[{"kind":"UNIT","sourceStart":0,"sourceEnd":1,"targetStart":2,"targetEnd":null,""" +
            """"detail":"d","alternatives":[]}]"""
        assertRejected("decode partial target") { JsonColumns.decodeFlags(stored) }
    }

    /** 疑点区间：0 ≤ start ≤ end。空区间（start == end）先允许，含义由 T-21 决定。 */
    @Test
    fun flagRangesMustBeOrderedAndNonNegative() {
        fun flag(ss: Int, se: Int, ts: Int?, te: Int?) = SuspectFlag(SuspectKind.UNIT, ss, se, ts, te, "d", emptyList())
        val bad = listOf(flag(-1, 1, null, null), flag(3, 2, null, null), flag(0, 1, -1, 0), flag(0, 1, 5, 4))
        for (f in bad) assertRejected("flag $f") { JsonColumns.encodeFlags(listOf(f)) }
        val ok = listOf(flag(0, 0, null, null), flag(0, 1, 2, 2), flag(2, 13, 2, 5))
        assertEquals(ok, JsonColumns.decodeFlags(JsonColumns.encodeFlags(ok)))
    }

    /**
     * 五个 JSON 列都能经公开 DAO 原样写入：实体构造时一律先解码一遍，坏数据写不进去，以后也就不会读不出来。
     * 例子取自 Codex 窄复核：flagsJson 里 targetStart=2、targetEnd=null。
     */
    @Test
    fun everyJsonColumnIsValidatedOnConstruction() {
        val partialTarget = """[{"kind":"UNIT","sourceStart":0,"sourceEnd":1,"targetStart":2,"targetEnd":null,""" +
            """"detail":"d","alternatives":[]}]"""
        val translation = Fixtures.translation.toEntity()
        val course = Fixtures.course.toEntity()
        val term = Fixtures.term.toEntity()
        val bad = mapOf<String, () -> Any>(
            "flags partial target" to { translation.copy(flagsJson = partialTarget) },
            "flags not json" to { translation.copy(flagsJson = "{") },
            "termUsage missing field" to { translation.copy(termUsageJson = """[{"termId":"t"}]""") },
            "syllabusKeywords not list" to { course.copy(syllabusKeywordsJson = """{"a":1}""") },
            "surfaceForms not json" to { term.copy(surfaceFormsJson = "binary heaps") }
        )
        for ((case, build) in bad) assertRejected(case, build)
        assertEquals(translation, translation.copy())
        assertEquals(course, course.copy())
        assertEquals(term, term.copy())
    }
}
