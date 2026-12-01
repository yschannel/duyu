package app.ferry.core.domain.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SegmentIdTest {
    private val course1 = "c0ffee00-0000-4000-8000-000000000001"
    private val course2 = "c0ffee00-0000-4000-8000-000000000002"

    // sha256(b"ferry golden")，期望值由 Python hashlib 独立算出，不从实现里抄
    private val hash = "c4dc8f7e6b5575ad406015241c2d4aa4a0174a081c6a484024a4d8771d45f2bd"

    private data class Golden(
        val parserVersion: Int,
        val courseId: String,
        val path: String,
        val text: String,
        val expected: String
    )

    // data-model.md 第 1 节：sha256("$parserVersion/$courseId/$contentHash/$structurePath/$normalizedText").take(16)
    private val goldens = listOf(
        Golden(1, course1, "ch3/sec2/p5", "A binary heap is a tree.", "4e2cb86e1018a7c8"),
        // 空白合并、去首尾空白（含 U+00A0、换行）后与上一条同 ID
        Golden(1, course1, "ch3/sec2/p5", "  A  binary\u00A0heap\n is a tree.  ", "4e2cb86e1018a7c8"),
        Golden(2, course1, "ch3/sec2/p5", "A binary heap is a tree.", "69997a390310e8f1"),
        Golden(1, course2, "ch3/sec2/p5", "A binary heap is a tree.", "d056bb6057593652"),
        // 版本号写成十进制、不补零；补充平面字符按 UTF-8 编码
        Golden(12, course1, "ch1/sec0/p1", "\uD835\uDC65 = 2 \u00B7 y", "7a9fe0b2c2449703")
    )

    @Test
    fun matchesGoldenSamples() {
        for (g in goldens) {
            assertEquals(g.toString(), g.expected, segmentId(g.parserVersion, g.courseId, hash, g.path, g.text))
        }
    }

    @Test
    fun hashInputStartsWithVersionPrefix() {
        val input = segmentIdInput(1, course1, hash, "ch3/sec2/p5", " A\tbinary  heap ")
        assertEquals("1/$course1/$hash/ch3/sec2/p5/A binary heap", input)
    }

    private data class Variant(val name: String, val parserVersion: Int, val courseId: String, val sameAsBase: Boolean)

    @Test
    fun idChangesOnlyWithVersionOrCourse() {
        val base = segmentId(1, course1, hash, "ch1/sec1/p1", "Text")
        val variants = listOf(
            Variant("同版本同课程", 1, course1, true),
            Variant("parserVersion 不同", 2, course1, false),
            Variant("courseId 不同", 1, course2, false),
            Variant("两者都不同", 2, course2, false)
        )
        for (v in variants) {
            val id = segmentId(v.parserVersion, v.courseId, hash, "ch1/sec1/p1", "Text")
            if (v.sameAsBase) assertEquals(v.name, base, id) else assertNotEquals(v.name, base, id)
        }
    }

    @Test
    fun sha256HexOfBytesIsLowercaseHex() {
        assertEquals(hash, sha256Hex("ferry golden".toByteArray(Charsets.UTF_8)))
    }
}
