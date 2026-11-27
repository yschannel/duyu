package app.ferry.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import app.ferry.core.database.dao.CorrectionDao
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.dao.MasteryDao
import app.ferry.core.database.dao.ProvenanceDao
import app.ferry.core.database.dao.ReadingDayDao
import app.ferry.core.database.dao.SegmentDao
import app.ferry.core.database.dao.TermBindingDao
import app.ferry.core.database.dao.TermDao
import app.ferry.core.database.dao.TranslationDao
import app.ferry.core.database.entity.CorrectionEntity
import app.ferry.core.database.entity.CourseSpaceEntity
import app.ferry.core.database.entity.DocumentEntity
import app.ferry.core.database.entity.MasteryEntity
import app.ferry.core.database.entity.ProvenanceEntity
import app.ferry.core.database.entity.ReadingDayEntity
import app.ferry.core.database.entity.SegmentEntity
import app.ferry.core.database.entity.SenseEntity
import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.database.entity.TermEntity
import app.ferry.core.database.entity.TranslationEntity

/**
 * Room v1（data-model.md 第 6 节）。改表结构必须同时导出 schema、写迁移、写迁移测试（android/AGENTS.md）。
 * 有外键的库 Room 打开时会执行 PRAGMA foreign_keys = ON。
 */
@Database(
    entities = [
        CourseSpaceEntity::class,
        DocumentEntity::class,
        SegmentEntity::class,
        TermEntity::class,
        SenseEntity::class,
        TermBindingEntity::class,
        TranslationEntity::class,
        CorrectionEntity::class,
        MasteryEntity::class,
        ProvenanceEntity::class,
        ReadingDayEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class FerryDatabase : RoomDatabase() {
    abstract fun courseSpaceDao(): CourseSpaceDao

    abstract fun documentDao(): DocumentDao

    abstract fun segmentDao(): SegmentDao

    abstract fun termDao(): TermDao

    abstract fun termBindingDao(): TermBindingDao

    abstract fun translationDao(): TranslationDao

    abstract fun correctionDao(): CorrectionDao

    abstract fun masteryDao(): MasteryDao

    abstract fun provenanceDao(): ProvenanceDao

    abstract fun readingDayDao(): ReadingDayDao
}
