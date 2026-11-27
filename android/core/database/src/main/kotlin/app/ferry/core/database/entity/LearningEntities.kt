package app.ferry.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.ferry.core.database.mapping.JsonColumns

@Entity(
    tableName = "translation",
    primaryKeys = ["segmentId", "bindingFingerprint"],
    foreignKeys = [
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class TranslationEntity(
    val segmentId: String,
    val bindingFingerprint: String,
    val text: String,
    @ColumnInfo(name = "termUsage") val termUsageJson: String,
    @ColumnInfo(name = "flags") val flagsJson: String,
    val confidence: Float,
    val modelId: String,
    val promptVersion: String,
    val isOffline: Boolean,
    val createdAt: Long
) {
    init {
        // data-model.md 第 2 节、ADR-0003 D13：与绑定同一取值范围
        requireConfidence(confidence, "translation confidence")
        // 两个 JSON 列能经公开 DAO 原样写入：构造时先解码一遍（含疑点区间检查）
        JsonColumns.decodeTermUsage(termUsageJson)
        JsonColumns.decodeFlags(flagsJson)
    }
}

// termId、fromSenseId、toSenseId 不加外键：契约只规定随课程级联（data-model.md 第 6 节）
@Entity(
    tableName = "correction",
    foreignKeys = [
        ForeignKey(
            entity = CourseSpaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    // seq 本机单调递增、决定"最近一次"（data-model.md 第 1 节）：唯一，最近一次不会并列
    indices = [Index("courseId"), Index(value = ["seq"], unique = true)]
)
data class CorrectionEntity(
    @PrimaryKey val id: String,
    val courseId: String,
    val termId: String,
    val fromSenseId: String,
    val toSenseId: String,
    @ColumnInfo(name = "changes") val changesJson: String,
    val createdAt: Long,
    val seq: Long,
    val undone: Boolean
) {
    init {
        // CorrectionDao 直接收原始 JSON：构造时先解码一遍（含置信度、区间检查），坏数据写不进去
        JsonColumns.decodeChanges(changesJson)
    }
}

@Entity(
    tableName = "mastery",
    foreignKeys = [
        ForeignKey(
            entity = TermEntity::class,
            parentColumns = ["id"],
            childColumns = ["termId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MasteryEntity(
    @PrimaryKey val termId: String,
    val state: String,
    val stability: Float?,
    val difficulty: Float?,
    val lastReviewAt: Long?
) {
    init {
        requireFiniteOrNull(listOf(stability, difficulty), "mastery parameters")
    }
}

@Entity(
    tableName = "provenance",
    foreignKeys = [
        ForeignKey(
            entity = TermEntity::class,
            parentColumns = ["id"],
            childColumns = ["termId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["docId"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index("termId"), Index("docId"), Index("segmentId")]
)
data class ProvenanceEntity(
    @PrimaryKey val id: String,
    val termId: String,
    val kind: String,
    val docId: String?,
    val segmentId: String?,
    val page: Int?,
    val at: Long
)
