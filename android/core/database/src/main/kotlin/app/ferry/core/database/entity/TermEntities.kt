package app.ferry.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.ferry.core.database.mapping.JsonColumns

@Entity(
    tableName = "term",
    foreignKeys = [
        ForeignKey(
            entity = CourseSpaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["courseId"],
            onDelete = ForeignKey.CASCADE
        ),
        // 与 sense.termId 互相引用：延迟到提交时检查，新建术语时先写 term、sense 再提交。
        // RESTRICT 的删除检查不受 deferred 影响，被选中的义项当下就删不掉（ADR-0003 D12）
        ForeignKey(
            entity = SenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["chosenSenseId"],
            onDelete = ForeignKey.RESTRICT,
            deferred = true
        )
    ],
    indices = [
        Index(value = ["courseId", "lemmaKey"], unique = true),
        Index("chosenSenseId")
    ]
)
data class TermEntity(
    @PrimaryKey val id: String,
    val courseId: String,
    val lemma: String,
    // 由 lemma 派生（core/model 的 lemmaKey），只用于业务唯一键
    val lemmaKey: String,
    @ColumnInfo(name = "surfaceForms") val surfaceFormsJson: String,
    val chosenSenseId: String
) {
    init {
        JsonColumns.decodeStrings(surfaceFormsJson)
    }
}

@Entity(
    tableName = "sense",
    foreignKeys = [
        ForeignKey(
            entity = TermEntity::class,
            parentColumns = ["id"],
            childColumns = ["termId"],
            onDelete = ForeignKey.CASCADE,
            deferred = true
        )
    ],
    indices = [Index(value = ["termId", "subjectTag", "translation"], unique = true)]
)
data class SenseEntity(
    @PrimaryKey val id: String,
    val termId: String,
    val subjectTag: String,
    val translation: String,
    val gloss: String,
    val authority: String
)

@Entity(
    tableName = "term_binding",
    primaryKeys = ["segmentId", "startIndex", "endIndex"],
    foreignKeys = [
        ForeignKey(
            entity = SegmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE
        ),
        // 不用 RESTRICT：删除课程时两条级联的先后由建表顺序决定，RESTRICT 会让删除随顺序失败。
        // NO ACTION + 延迟检查：提交时仍被引用就拒绝（ADR-0003 D12）
        ForeignKey(
            entity = SenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["senseId"],
            onDelete = ForeignKey.NO_ACTION,
            deferred = true
        )
    ],
    indices = [Index("senseId")]
)
data class TermBindingEntity(
    val segmentId: String,
    val termId: String,
    val senseId: String,
    // START / END 是 SQL 关键字；UTF-16 码元偏移，左闭右开
    @ColumnInfo(name = "startIndex") val start: Int,
    @ColumnInfo(name = "endIndex") val end: Int,
    val confidence: Float
) {
    init {
        requireRange(start, end, "binding range")
        requireConfidence(confidence, "binding confidence")
    }
}
