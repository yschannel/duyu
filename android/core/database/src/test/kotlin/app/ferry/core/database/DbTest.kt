package app.ferry.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import app.ferry.core.database.mapping.toEntity
import app.ferry.core.model.Term
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.robolectric.RuntimeEnvironment

/** 每个测试一个新的内存数据库。原始 SQL 只用于测试里的删除和计数（Beta 0.1 没有删除功能）。 */
abstract class DbTest {
    protected lateinit var db: FerryDatabase

    @Before
    fun openDb() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), FerryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDb() = db.close()

    protected fun exec(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    protected fun count(table: String): Long = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
        it.moveToFirst()
        it.getLong(0)
    }

    protected fun queryLong(sql: String): Long? = db.openHelper.readableDatabase.query(sql).use {
        it.moveToFirst()
        if (it.isNull(0)) null else it.getLong(0)
    }

    protected suspend fun insertTerm(term: Term) = db.writeTransaction {
        db.termDao().insertTerm(term.toEntity())
        db.termDao().insertSenses(term.senses.map { it.toEntity(term.id) })
    }

    /** 写入 Fixtures 里的整门课：每张表至少一行。 */
    protected suspend fun seedAll() {
        db.courseSpaceDao().insert(Fixtures.course.toEntity())
        db.documentDao().insert(Fixtures.document.toEntity())
        db.segmentDao().insertAll(Fixtures.segments.map { it.toEntity() })
        insertTerm(Fixtures.term)
        db.termBindingDao().insertAll(listOf(Fixtures.binding.toEntity(), Fixtures.bindingToOther.toEntity()))
        db.translationDao().insert(Fixtures.translation.toEntity())
        db.correctionDao().insert(Fixtures.correction.toEntity())
        db.masteryDao().insert(Fixtures.mastery.toEntity())
        db.provenanceDao().insert(Fixtures.provenance.toEntity())
        db.readingDayDao().insert(Fixtures.readingDay.toEntity())
    }

    protected inline fun assertConstraintFails(block: () -> Unit) {
        try {
            block()
        } catch (expected: SQLiteConstraintException) {
            return
        }
        fail("expected SQLiteConstraintException")
    }

    companion object {
        val ALL_TABLES = listOf(
            "course_space", "document", "segment", "term", "sense", "term_binding",
            "translation", "correction", "mastery", "provenance", "reading_day"
        )
    }
}
