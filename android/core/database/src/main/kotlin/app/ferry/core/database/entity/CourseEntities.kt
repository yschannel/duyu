package app.ferry.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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
)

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
)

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
        val box = listOf(bboxLeft, bboxTop, bboxRight, bboxBottom)
        requireFiniteOrNull(box, "bbox")
        require(box.all { it == null } || box.none { it == null }) { "bbox columns must be all null or all set" }
    }
}

/**
 * 可空 REAL 列的不变式（构造即检查，经映射或直接交给 DAO 都一样）：SQLite 把 NaN 存成 NULL，
 * 可空列会悄悄变成"部分为空"或丢值；无穷大也不是合法的坐标或参数。
 * NOT NULL 的 REAL 列不需要：NaN 在那里会被 NOT NULL 约束当下拒绝。
 */
internal fun requireFiniteOrNull(values: List<Float?>, field: String) {
    require(values.all { it == null || it.isFinite() }) { "$field must be finite" }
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
data class ReadingDayEntity(val courseId: String, val localDate: String, val dwellMs: Long)
