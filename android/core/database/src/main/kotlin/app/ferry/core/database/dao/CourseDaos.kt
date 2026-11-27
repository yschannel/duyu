package app.ferry.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.ferry.core.database.entity.CourseSpaceEntity
import app.ferry.core.database.entity.DocumentEntity
import app.ferry.core.database.entity.ReadingDayEntity
import app.ferry.core.database.entity.SegmentEntity

// 插入一律 ABORT（Room 默认）：撞主键或唯一键时报错，不静默覆盖

@Dao
interface CourseSpaceDao {
    @Insert
    suspend fun insert(course: CourseSpaceEntity)

    @Query("SELECT * FROM course_space WHERE id = :id")
    suspend fun get(id: String): CourseSpaceEntity?
}

@Dao
interface DocumentDao {
    @Insert
    suspend fun insert(document: DocumentEntity)

    @Query("SELECT * FROM document WHERE id = :id")
    suspend fun get(id: String): DocumentEntity?

    /** 按业务唯一键查找（data-model.md 第 1 节）。 */
    @Query(
        "SELECT * FROM document WHERE courseId = :courseId AND contentHash = :contentHash " +
            "AND parserVersion = :parserVersion"
    )
    suspend fun findByKey(courseId: String, contentHash: String, parserVersion: Int): DocumentEntity?
}

@Dao
interface SegmentDao {
    @Insert
    suspend fun insertAll(segments: List<SegmentEntity>)

    @Query("SELECT * FROM segment WHERE docId = :docId ORDER BY readingOrder")
    suspend fun getByDocument(docId: String): List<SegmentEntity>
}

@Dao
interface ReadingDayDao {
    @Insert
    suspend fun insert(day: ReadingDayEntity)

    @Query("SELECT * FROM reading_day WHERE courseId = :courseId AND localDate = :localDate")
    suspend fun get(courseId: String, localDate: String): ReadingDayEntity?
}
