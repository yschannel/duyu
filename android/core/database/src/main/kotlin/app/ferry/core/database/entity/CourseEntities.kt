package app.ferry.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.ferry.core.database.mapping.JsonColumns

// Room 实体只用基本类型和 String：枚举存 name，列表存 JSON 文本，转换都在 mapping/ 里做

@Entity(tableName = "course_space")
data class CourseSpaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val subject: String,
    val textbook: String?,
    @ColumnInfo(name = "syllabusKeywords") val syllabusKeywordsJson: String,
    val glossaryVersion: Long,
    val createdAt: Long
) {
    init {
        requireNonNegative(glossaryVersion, "glossaryVersion")
        JsonColumns.decodeStrings(syllabusKeywordsJson)
    }
}

@Entity(
    tableName = "document",
    foreignKeys = [
        ForeignKey(
            entity = CourseSpaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    // 业务唯一键（data-model.md 第 1 节）：重新导入同一文件到同一门课时据此找到已有文档
    indices = [Index(value = ["courseId", "contentHash", "parserVersion"], unique = true)]
)
data class DocumentEntity(
    @PrimaryKey val id: String,
    val courseId: String,
    val title: String,
    val source: String,
    val contentHash: String,
    val parserVersion: Int,
    val pageCount: Int,
    val importedAt: Long
) {
    init {
        // data-model.md 第 1 节：parserVersion 从 1 开始
        require(parserVersion >= 1) { "parserVersion must start at 1" }
        requireNonNegative(pageCount.toLong(), "pageCount")
    }
}

@Entity(
    tableName = "segment",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["docId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("docId")]
)
data class SegmentEntity(
    @PrimaryKey val id: String,
    val docId: String,
    // ORDER 是 SQL 关键字，列名换掉，免得手写查询要加引号
    @ColumnInfo(name = "readingOrder") val order: Int,
    val structurePath: String,
    val role: String,
    val text: String,
    val page: Int,
    // BBox 拆成四列：要么全空，要么全有值
    val bboxLeft: Float?,
    val bboxTop: Float?,
    val bboxRight: Float?,
    val bboxBottom: Float?,
    val termsExtractedAt: Long?
) {
    init {
        requireNonNegative(order.toLong(), "order")
        requireNonNegative(page.toLong(), "page")
        val box = listOf(bboxLeft, bboxTop, bboxRight, bboxBottom)
        requireFiniteOrNull(box, "bbox")
        require(box.all { it == null } || box.none { it == null }) { "bbox columns must be all null or all set" }
    }
}

@Entity(
    tableName = "reading_day",
    primaryKeys = ["courseId", "localDate"],
    foreignKeys = [
        ForeignKey(
            entity = CourseSpaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ReadingDayEntity(val courseId: String, val localDate: String, val dwellMs: Long) {
    init {
        requireNonNegative(dwellMs, "dwellMs")
    }
}
