package app.ferry.core.database.mapping

import app.ferry.core.database.entity.CorrectionEntity
import app.ferry.core.database.entity.MasteryEntity
import app.ferry.core.database.entity.ProvenanceEntity
import app.ferry.core.database.entity.TranslationEntity
import app.ferry.core.model.Correction
import app.ferry.core.model.Mastery
import app.ferry.core.model.Provenance
import app.ferry.core.model.ProvenanceKind
import app.ferry.core.model.TermState
import app.ferry.core.model.Translation

// 译文、纠错、掌握度、出处的映射；JSON 列经 JsonColumns

fun Translation.toEntity() = TranslationEntity(
    segmentId = segmentId,
    bindingFingerprint = bindingFingerprint,
    text = text,
    termUsageJson = JsonColumns.encodeTermUsage(termUsage),
    flagsJson = JsonColumns.encodeFlags(flags),
    confidence = confidence,
    modelId = modelId,
    promptVersion = promptVersion,
    isOffline = isOffline,
    createdAt = createdAt
)

fun TranslationEntity.toModel() = Translation(
    segmentId = segmentId,
    bindingFingerprint = bindingFingerprint,
    text = text,
    termUsage = JsonColumns.decodeTermUsage(termUsageJson),
    flags = JsonColumns.decodeFlags(flagsJson),
    confidence = confidence,
    modelId = modelId,
    promptVersion = promptVersion,
    isOffline = isOffline,
    createdAt = createdAt
)

fun Correction.toEntity() = CorrectionEntity(
    id = id,
    courseId = courseId,
    termId = termId,
    fromSenseId = fromSenseId,
    toSenseId = toSenseId,
    changesJson = JsonColumns.encodeChanges(changes),
    createdAt = createdAt,
    seq = seq,
    undone = undone
)

fun CorrectionEntity.toModel() = Correction(
    id = id,
    courseId = courseId,
    termId = termId,
    fromSenseId = fromSenseId,
    toSenseId = toSenseId,
    changes = JsonColumns.decodeChanges(changesJson),
    createdAt = createdAt,
    seq = seq,
    undone = undone
)

fun Mastery.toEntity() = MasteryEntity(
    termId,
    state.name,
    stability.requireFinite("stability"),
    difficulty.requireFinite("difficulty"),
    lastReviewAt
)

fun MasteryEntity.toModel() = Mastery(termId, TermState.valueOf(state), stability, difficulty, lastReviewAt)

fun Provenance.toEntity() = ProvenanceEntity(id, termId, kind.name, docId, segmentId, page, at)

fun ProvenanceEntity.toModel() = Provenance(id, termId, ProvenanceKind.valueOf(kind), docId, segmentId, page, at)
