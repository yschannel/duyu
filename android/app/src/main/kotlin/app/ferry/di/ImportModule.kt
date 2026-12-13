package app.ferry.di

import android.content.Context
import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.network.FerryApiClient
import app.ferry.importer.ContentPdfImport
import app.ferry.importer.DocumentImporter
import app.ferry.importer.ImportPdf
import app.ferry.importer.PdfImporter
import app.ferry.importer.PdfTextExtractor
import app.ferry.importer.TermAnalyzer
import app.ferry.reader.DocumentAnalysis
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

/** 导入管线（T-15a）：导入原文、术语抽取续跑；导入到哪门课由课程主页给出（T-16a）。跨表写入只经 core/database 的事务写入类。 */
@Module
@InstallIn(SingletonComponent::class)
object ImportModule {
    private fun newId(): String = UUID.randomUUID().toString()

    @Provides
    fun importPdf(@ApplicationContext context: Context, db: FerryDatabase): ImportPdf = ContentPdfImport(
        resolver = context.contentResolver,
        importer = DocumentImporter(
            writer = ImportWriter(db),
            pdf = PdfImporter(PdfTextExtractor(context)),
            newId = ::newId,
            now = System::currentTimeMillis,
            parseDispatcher = Dispatchers.Default
        ),
        ioDispatcher = Dispatchers.IO
    )

    @Provides
    @Singleton
    fun termAnalyzer(db: FerryDatabase, api: FerryApiClient): TermAnalyzer = TermAnalyzer(
        documents = db.documentDao(),
        courses = db.courseSpaceDao(),
        writer = ExtractionWriter(db),
        api = api::extractTerms
    )

    @Provides
    fun documentAnalysis(analyzer: TermAnalyzer): DocumentAnalysis = DocumentAnalysis(analyzer::resume)
}
