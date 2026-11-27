package app.ferry.core.database.mapping

import app.ferry.core.database.Fixtures
import app.ferry.core.model.Authority
import app.ferry.core.model.Mastery
import app.ferry.core.model.TermState
import org.junit.Assert.assertEquals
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
}
