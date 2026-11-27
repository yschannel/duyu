package app.ferry.core.database.mapping

import app.ferry.core.database.entity.CourseSpaceEntity
import app.ferry.core.database.entity.DocumentEntity
import app.ferry.core.database.entity.ReadingDayEntity
import app.ferry.core.database.entity.SegmentEntity
import app.ferry.core.model.BBox
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.DocSource
import app.ferry.core.model.Document
import app.ferry.core.model.ReadingDay
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject

// 领域模型 ↔ Room 实体。枚举按 name 存：改枚举常量名等于改存储格式，需要迁移

fun CourseSpace.toEntity() = CourseSpaceEntity(
    id = id,
    name = name,
    subject = subject.name,
    textbook = textbook,
    syllabusKeywordsJson = JsonColumns.encodeStrings(syllabusKeywords),
    glossaryVersion = glossaryVersion,
    createdAt = createdAt
)

fun CourseSpaceEntity.toModel() = CourseSpace(
    id = id,
    name = name,
    subject = Subject.valueOf(subject),
    textbook = textbook,
    syllabusKeywords = JsonColumns.decodeStrings(syllabusKeywordsJson),
    glossaryVersion = glossaryVersion,
    createdAt = createdAt
)

fun Document.toEntity() = DocumentEntity(
    id = id,
    courseId = courseId,
    title = title,
    source = source.name,
    contentHash = contentHash,
    parserVersion = parserVersion,
    pageCount = pageCount,
    importedAt = importedAt
)

fun DocumentEntity.toModel() = Document(
    id = id,
    courseId = courseId,
    title = title,
    source = DocSource.valueOf(source),
    contentHash = contentHash,
    parserVersion = parserVersion,
    pageCount = pageCount,
    importedAt = importedAt
)

fun Segment.toEntity() = SegmentEntity(
    id = id,
    docId = docId,
    order = order,
    structurePath = structurePath,
    role = role.name,
    text = text,
    page = page,
    bboxLeft = bbox?.left.requireFinite("bbox.left"),
    bboxTop = bbox?.top.requireFinite("bbox.top"),
    bboxRight = bbox?.right.requireFinite("bbox.right"),
    bboxBottom = bbox?.bottom.requireFinite("bbox.bottom"),
    termsExtractedAt = termsExtractedAt
)

/**
 * 可空 REAL 列的写入守卫：SQLite 把 NaN 存成 NULL，可空列会悄悄变成"部分为空"、读回时报错；
 * 无穷大也不是合法的坐标或参数。NOT NULL 列不需要：NaN 在那里会被 NOT NULL 约束当下拒绝。
 */
internal fun Float?.requireFinite(field: String): Float? {
    require(this == null || isFinite()) { "$field must be finite" }
    return this
}

fun SegmentEntity.toModel() = Segment(
    id = id,
    docId = docId,
    order = order,
    structurePath = structurePath,
    role = SegmentRole.valueOf(role),
    text = text,
    page = page,
    bbox = bbox(),
    termsExtractedAt = termsExtractedAt
)

private fun SegmentEntity.bbox(): BBox? {
    if (listOf(bboxLeft, bboxTop, bboxRight, bboxBottom).all { it == null }) return null
    // 只有部分列有值说明数据已损坏，直接报错，不猜一个框
    val partial = { "segment $id has a partial bbox" }
    return BBox(
        checkNotNull(bboxLeft, partial),
        checkNotNull(bboxTop, partial),
        checkNotNull(bboxRight, partial),
        checkNotNull(bboxBottom, partial)
    )
}

fun ReadingDay.toEntity() = ReadingDayEntity(courseId = courseId, localDate = localDate, dwellMs = dwellMs)

fun ReadingDayEntity.toModel() = ReadingDay(courseId = courseId, localDate = localDate, dwellMs = dwellMs)
