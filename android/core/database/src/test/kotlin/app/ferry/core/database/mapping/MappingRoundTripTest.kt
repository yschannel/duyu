package app.ferry.core.database.mapping

import app.ferry.core.database.Fixtures
import app.ferry.core.model.Authority
import app.ferry.core.model.BBox
import app.ferry.core.model.Mastery
import app.ferry.core.model.TermState
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** 领域模型 → Room 实体 → 领域模型，必须得到相同的值。 */
class MappingRoundTripTest {
    @Test
    fun courseSpace() {
        for (c in listOf(Fixtures.course, Fixtures.otherCourse, Fixtures.course.copy(syllabusKeywords = emptyList()))) {
            assertEquals(c, c.toEntity().toModel())
        }
    }

    @Test
    fun documentAndSegments() {
        assertEquals(Fixtures.document, Fixtures.document.toEntity().toModel())
        val segments = Fixtures.segments + Fixtures.segments[0].copy(id = "z", termsExtractedAt = Fixtures.T0)
        for (s in segments) assertEquals(s, s.toEntity().toModel())
    }

    @Test
    fun termKeepsSensesInOrderAndStoresLemmaKey() {
        val term = Fixtures.term.copy(lemma = "Binary\u00A0 Heap")
        val entity = term.toEntity()
        assertEquals("binary heap", entity.lemmaKey)
        assertEquals(term, entity.toModel(term.senses.map { it.toEntity(term.id) }))
    }

    @Test
    fun senseCarriesItsTerm() {
        for (authority in Authority.entries) {
            val sense = Fixtures.chosenSense.copy(authority = authority)
            val entity = sense.toEntity(Fixtures.term.id)
            assertEquals(Fixtures.term.id, entity.termId)
            assertEquals(sense, entity.toModel())
        }
    }

    @Test
    fun bindingTranslationCorrection() {
        assertEquals(Fixtures.binding, Fixtures.binding.toEntity().toModel())
        assertEquals(Fixtures.translation, Fixtures.translation.toEntity().toModel())
        val offline = Fixtures.translation.copy(isOffline = true, termUsage = emptyList(), flags = emptyList())
        assertEquals(offline, offline.toEntity().toModel())
        assertEquals(Fixtures.correction, Fixtures.correction.toEntity().toModel())
        val undone = Fixtures.correction.copy(undone = true, changes = emptyList())
        assertEquals(undone, undone.toEntity().toModel())
    }

    @Test
    fun masteryProvenanceReadingDay() {
        val full = Mastery(Fixtures.term.id, TermState.USABLE, 2.5f, 0.3f, Fixtures.T0)
        for (m in listOf(Fixtures.mastery, full)) assertEquals(m, m.toEntity().toModel())
        val bare = Fixtures.provenance.copy(docId = null, segmentId = null, page = null)
        for (p in listOf(Fixtures.provenance, bare)) assertEquals(p, p.toEntity().toModel())
        assertEquals(Fixtures.readingDay, Fixtures.readingDay.toEntity().toModel())
    }

    /** SQLite 把 NaN 存成 NULL：可空的 REAL 列会悄悄变成"部分为空"，写入前就要拒绝非有限值。 */
    @Test
    fun nonFiniteFloatsInNullableColumnsAreRejected() {
        val badBoxes = listOf(
            BBox(Float.NaN, 1f, 2f, 3f),
            BBox(0f, Float.POSITIVE_INFINITY, 2f, 3f),
            BBox(0f, 1f, Float.NEGATIVE_INFINITY, 3f),
            BBox(0f, 1f, 2f, Float.NaN)
        )
        val badMastery = listOf(
            Fixtures.mastery.copy(stability = Float.NaN),
            Fixtures.mastery.copy(difficulty = Float.POSITIVE_INFINITY)
        )
        val writes = badBoxes.map { box -> { Fixtures.segments[0].copy(bbox = box).toEntity() } } +
            badMastery.map { m -> { m.toEntity() } }
        for ((i, write) in writes.withIndex()) {
            try {
                write()
                fail("case $i: expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                // 预期：拒绝写入
            }
        }
    }
}
