package app.ferry.core.database.mapping

import app.ferry.core.database.entity.SenseEntity
import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.database.entity.TermEntity
import app.ferry.core.model.Authority
import app.ferry.core.model.Sense
import app.ferry.core.model.Term
import app.ferry.core.model.TermBinding
import app.ferry.core.model.lemmaKey

/** Term.senses 单独成表（data-model.md 第 6 节），用 [Sense.toEntity] 分别写入。 */
fun Term.toEntity() = TermEntity(
    id = id,
    courseId = courseId,
    lemma = lemma,
    lemmaKey = lemmaKey(lemma),
    surfaceFormsJson = JsonColumns.encodeStrings(surfaceForms),
    chosenSenseId = chosenSenseId
)

fun TermEntity.toModel(senses: List<SenseEntity>) = Term(
    id = id,
    courseId = courseId,
    lemma = lemma,
    surfaceForms = JsonColumns.decodeStrings(surfaceFormsJson),
    senses = senses.map { it.toModel() },
    chosenSenseId = chosenSenseId
)

fun Sense.toEntity(termId: String) = SenseEntity(
    id = id,
    termId = termId,
    subjectTag = subjectTag,
    translation = translation,
    gloss = gloss,
    authority = authority.name
)

fun SenseEntity.toModel() = Sense(
    id = id,
    subjectTag = subjectTag,
    translation = translation,
    gloss = gloss,
    authority = Authority.valueOf(authority)
)

fun TermBinding.toEntity() = TermBindingEntity(segmentId, termId, senseId, start, end, confidence)

fun TermBindingEntity.toModel() = TermBinding(segmentId, termId, senseId, start, end, confidence)
