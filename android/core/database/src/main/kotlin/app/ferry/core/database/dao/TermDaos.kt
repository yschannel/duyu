package app.ferry.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.ferry.core.database.entity.CorrectionEntity
import app.ferry.core.database.entity.MasteryEntity
import app.ferry.core.database.entity.ProvenanceEntity
import app.ferry.core.database.entity.SenseEntity
import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.database.entity.TermEntity
import app.ferry.core.database.entity.TranslationEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.Term

// term、sense、term_binding 有延迟外键：写入方法是 internal，只能在本模块的事务写入类里、
// 经 writeTransaction 调用。单独调用时 Room 给 @Insert 包的事务会在 COMMIT 时失败，
// 而 SQLite 不回滚失败的 COMMIT，连接上会留下开着的事务（见 WriteTransaction.kt）

@Dao
abstract class TermDao {
    /** term 与 sense 互相引用：新建术语时在同一个 writeTransaction 里先写 term 再写 sense（第 6 节）。 */
    @Insert
    internal abstract suspend fun insertTerm(term: TermEntity)

    @Insert
    internal abstract suspend fun insertSenses(senses: List<SenseEntity>)

    /** 抽取写入时合并 surfaceForms（data-model.md 第 1 节）。 */
    @Update
    internal abstract suspend fun updateTerm(term: TermEntity)

    @Query("SELECT * FROM term WHERE id = :id")
    abstract suspend fun getTermEntity(id: String): TermEntity?

    /** 按业务唯一键 (courseId, lemmaKey) 查找（data-model.md 第 1 节）。 */
    @Query("SELECT * FROM term WHERE courseId = :courseId AND lemmaKey = :lemmaKey")
    abstract suspend fun findByLemmaKey(courseId: String, lemmaKey: String): TermEntity?

    /** 按业务唯一键 (termId, subjectTag, translation) 查找义项。 */
    @Query("SELECT * FROM sense WHERE termId = :termId AND subjectTag = :subjectTag AND translation = :translation")
    abstract suspend fun findSense(termId: String, subjectTag: String, translation: String): SenseEntity?

    /** 按写入顺序返回，读回的 Term.senses 与写入时的顺序一致。 */
    @Query("SELECT * FROM sense WHERE termId = :termId ORDER BY rowid")
    abstract suspend fun getSenses(termId: String): List<SenseEntity>

    /** 组装 Term.senses。 */
    @Transaction
    open suspend fun getTerm(id: String): Term? = getTermEntity(id)?.toModel(getSenses(id))
}

@Dao
abstract class TermBindingDao {
    @Insert
    internal abstract suspend fun insertAll(bindings: List<TermBindingEntity>)

    @Query("SELECT * FROM term_binding WHERE segmentId = :segmentId ORDER BY startIndex, endIndex")
    abstract suspend fun getBySegment(segmentId: String): List<TermBindingEntity>
}

@Dao
interface TranslationDao {
    @Insert
    suspend fun insert(translation: TranslationEntity)

    @Query("SELECT * FROM translation WHERE segmentId = :segmentId AND bindingFingerprint = :fingerprint")
    suspend fun get(segmentId: String, fingerprint: String): TranslationEntity?
}

@Dao
abstract class CorrectionDao {
    @Insert
    abstract suspend fun insert(correction: CorrectionEntity)

    /** changes 是撤销用的快照：只由事务写入类追加（迟到绑定，data-model.md 第 5 节第 8 步）。 */
    @Update
    internal abstract suspend fun update(correction: CorrectionEntity)

    @Query("SELECT * FROM correction WHERE id = :id")
    abstract suspend fun get(id: String): CorrectionEntity?

    /** 术语未撤销的纠错，按 seq 排成一条链 C1…Ck（data-model.md 第 5 节第 8 步）。 */
    @Query("SELECT * FROM correction WHERE termId = :termId AND undone = 0 ORDER BY seq")
    abstract suspend fun getActiveChain(termId: String): List<CorrectionEntity>
}

@Dao
interface MasteryDao {
    @Insert
    suspend fun insert(mastery: MasteryEntity)

    @Query("SELECT * FROM mastery WHERE termId = :termId")
    suspend fun get(termId: String): MasteryEntity?
}

@Dao
interface ProvenanceDao {
    @Insert
    suspend fun insert(provenance: ProvenanceEntity)

    @Query("SELECT * FROM provenance WHERE id = :id")
    suspend fun get(id: String): ProvenanceEntity?
}
