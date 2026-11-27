package app.ferry.core.database.entity

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * 可空 REAL 列的不变式放在实体类型里：不论经映射还是直接交给 DAO，带坏值的实体都构造不出来。
 * 原因：SQLite 把 NaN 存成 NULL，可空列会悄悄变成"部分为空"或丢值。
 */
class EntityInvariantTest {
    private fun segment(left: Float?, top: Float?, right: Float?, bottom: Float?) = SegmentEntity(
        id = "s",
        docId = "d",
        order = 0,
        structurePath = "p",
        role = "BODY",
        text = "t",
        page = 1,
        bboxLeft = left,
        bboxTop = top,
        bboxRight = right,
        bboxBottom = bottom,
        termsExtractedAt = null
    )

    private fun mastery(stability: Float?, difficulty: Float?) =
        MasteryEntity("t", "SEEN", stability, difficulty, lastReviewAt = null)

    private fun assertRejected(case: String, build: () -> Any) {
        try {
            build()
            fail("$case: expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // 预期：构造即失败
        }
    }

    @Test
    fun segmentBBoxMustBeFiniteAndAllOrNothing() {
        val nan = Float.NaN
        val inf = Float.POSITIVE_INFINITY
        val bad = mapOf<String, () -> Any>(
            "NaN left" to { segment(nan, 1f, 2f, 3f) },
            "+inf top" to { segment(0f, inf, 2f, 3f) },
            "-inf right" to { segment(0f, 1f, -inf, 3f) },
            "NaN bottom" to { segment(0f, 1f, 2f, nan) },
            "only left" to { segment(0f, null, null, null) },
            "missing bottom" to { segment(0f, 1f, 2f, null) }
        )
        for ((case, build) in bad) assertRejected(case, build)
        assertEquals(null, segment(null, null, null, null).bboxLeft)
        assertEquals(3f, segment(0f, 1f, 2f, 3f).bboxBottom)
    }

    @Test
    fun masteryParametersMustBeFinite() {
        val bad = mapOf<String, () -> Any>(
            "NaN stability" to { mastery(Float.NaN, null) },
            "inf stability" to { mastery(Float.NEGATIVE_INFINITY, 0.3f) },
            "NaN difficulty" to { mastery(null, Float.NaN) },
            "inf difficulty" to { mastery(2.5f, Float.POSITIVE_INFINITY) }
        )
        for ((case, build) in bad) assertRejected(case, build)
        assertEquals(2.5f, mastery(2.5f, 0.3f).stability)
        assertEquals(null, mastery(null, null).difficulty)
    }
}
