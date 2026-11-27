package app.ferry.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import app.ferry.core.database.entity.CorrectionEntity
import app.ferry.core.database.entity.MasteryEntity
import app.ferry.core.database.entity.ProvenanceEntity
import app.ferry.core.database.entity.SenseEntity
import app.ferry.core.database.entity.TermBindingEntity
import app.ferry.core.database.entity.TermEntity
import app.ferry.core.database.entity.TranslationEntity
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.Term

@Dao
abstract class TermDao {
    /** term 与 sense 互相引用，单独调用会在自动提交时失败；新建术语要放进同一个事务（第 6 节）。 */
    @Insert
    abstract suspend fun insertTerm(term: TermEntity)

    @Insert
    abstract suspend fun insertSenses(senses: List<SenseEntity>)

    @Query("SELECT * FROM term WHERE id = :id")
    abstract suspend fun getTermEntity(id: String): TermEntity?

    /** 按写入顺序返回，读回的 Term.senses 与写入时的顺序一致。 */
    @Query("SELECT * FROM sense WHERE termId = :termId ORDER BY rowid")
    abstract suspend fun getSenses(termId: String): List<SenseEntity>

    /** 组装 Term.senses。 */
    @Transaction
    open suspend fun getTerm(id: String): Term? = getTermEntity(id)?.toModel(getSenses(id))
}

@Dao
interface TermBindingDao {
    @Insert
    suspend fun insertAll(bindings: List<TermBindingEntity>)

    @Query("SELECT * FROM term_binding WHERE segmentId = :segmentId ORDER BY startIndex, endIndex")
    suspend fun getBySegment(segmentId: String): List<TermBindingEntity>
}

@Dao
interface TranslationDao {
    @Insert
    suspend fun insert(translation: TranslationEntity)

    @Query("SELECT * FROM translation WHERE segmentId = :segmentId AND bindingFingerprint = :fingerprint")
    suspend fun get(segmentId: String, fingerprint: String): TranslationEntity?
}

@Dao
interface CorrectionDao {
    @Insert
    suspend fun insert(correction: CorrectionEntity)

    @Query("SELECT * FROM correction WHERE id = :id")
    suspend fun get(id: String): CorrectionEntity?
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
