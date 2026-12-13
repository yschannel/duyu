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

    /** 课程主页的文档列表（T-16a，本人 12/13 同意新增）：本课的全部文档，最近导入的在前，同一时刻按 id。 */
    @Query("SELECT * FROM document WHERE courseId = :courseId ORDER BY importedAt DESC, id")
    suspend fun getByCourse(courseId: String): List<DocumentEntity>
}

@Dao
abstract class SegmentDao {
    @Insert
    abstract suspend fun insertAll(segments: List<SegmentEntity>)

    @Query("SELECT * FROM segment WHERE docId = :docId ORDER BY readingOrder")
    abstract suspend fun getByDocument(docId: String): List<SegmentEntity>

    /** 尚未抽取术语的段落，按阅读顺序（data-model.md 第 6 节"导入的提交单元"第 3、4 步）。 */
    @Query("SELECT * FROM segment WHERE docId = :docId AND termsExtractedAt IS NULL ORDER BY readingOrder")
    abstract suspend fun getPendingByDocument(docId: String): List<SegmentEntity>

    /** [ids] 里属于课程 [courseId] 的段落（经 document.courseId）；不存在或属于别的课的不返回。 */
    @Query(
        "SELECT segment.* FROM segment JOIN document ON segment.docId = document.id " +
            "WHERE document.courseId = :courseId AND segment.id IN (:ids)"
    )
    abstract suspend fun getInCourse(courseId: String, ids: List<String>): List<SegmentEntity>

    /** 只由抽取写入类调用：和绑定同一个事务里标为已抽取，只改仍未抽取的段落。 */
    @Query("UPDATE segment SET termsExtractedAt = :at WHERE id IN (:ids) AND termsExtractedAt IS NULL")
    internal abstract suspend fun markExtracted(ids: List<String>, at: Long): Int
}

@Dao
interface ReadingDayDao {
    @Insert
    suspend fun insert(day: ReadingDayEntity)

    @Query("SELECT * FROM reading_day WHERE courseId = :courseId AND localDate = :localDate")
    suspend fun get(courseId: String, localDate: String): ReadingDayEntity?
}
