package app.ferry.di

import android.content.Context
import androidx.room.Room
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.dao.MasteryDao
import app.ferry.core.database.dao.SegmentDao
import app.ferry.core.database.dao.TermBindingDao
import app.ferry.core.database.dao.TermDao
import app.ferry.core.database.dao.TranslationDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private const val DATABASE_NAME = "ferry.db"

/** 全应用一个 Room 实例；UI 层只拿 DAO，不直接碰 Room（android/AGENTS.md）。 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): FerryDatabase =
        Room.databaseBuilder(context, FerryDatabase::class.java, DATABASE_NAME).build()

    @Provides
    fun documentDao(db: FerryDatabase): DocumentDao = db.documentDao()

    @Provides
    fun segmentDao(db: FerryDatabase): SegmentDao = db.segmentDao()

    @Provides
    fun termBindingDao(db: FerryDatabase): TermBindingDao = db.termBindingDao()

    @Provides
    fun termDao(db: FerryDatabase): TermDao = db.termDao()

    @Provides
    fun translationDao(db: FerryDatabase): TranslationDao = db.translationDao()

    @Provides
    fun masteryDao(db: FerryDatabase): MasteryDao = db.masteryDao()
}
