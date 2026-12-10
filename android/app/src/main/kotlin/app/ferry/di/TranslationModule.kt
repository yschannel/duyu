package app.ferry.di

import app.ferry.core.database.FerryDatabase
import app.ferry.core.network.FerryApiClient
import app.ferry.reader.DocumentTranslation
import app.ferry.reader.TranslationRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** 阅读页的翻译请求与译文缓存（T-15b）。网络只经 FerryApiClient，读写只经 core/database 的 DAO。 */
@Module
@InstallIn(SingletonComponent::class)
object TranslationModule {
    @Provides
    @Singleton
    fun translationRepository(db: FerryDatabase, api: FerryApiClient): TranslationRepository =
        TranslationRepository(db = db, api = api::translate, now = System::currentTimeMillis)

    @Provides
    fun documentTranslation(repository: TranslationRepository): DocumentTranslation = repository
}
