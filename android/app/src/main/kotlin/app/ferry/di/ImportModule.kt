package app.ferry.di

import android.content.Context
import app.ferry.R
import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.FerryDatabase
import app.ferry.core.database.ImportWriter
import app.ferry.core.network.FerryApiClient
import app.ferry.importer.ContentPdfImport
import app.ferry.importer.DefaultCourse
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

/** 导入管线（T-15a）：导入原文、默认课程、术语抽取续跑。跨表写入只经 core/database 的事务写入类。 */
@Module
@InstallIn(SingletonComponent::class)
object ImportModule {
    private fun newId(): String = UUID.randomUUID().toString()

    @Provides
    @Singleton
    fun defaultCourse(@ApplicationContext context: Context, db: FerryDatabase): DefaultCourse = DefaultCourse(
        prefs = context.getSharedPreferences(DefaultCourse.PREFS_NAME, Context.MODE_PRIVATE),
        courses = db.courseSpaceDao(),
        name = context.getString(R.string.default_course_name),
        newId = ::newId,
        now = System::currentTimeMillis
    )

    @Provides
    fun importPdf(@ApplicationContext context: Context, db: FerryDatabase, course: DefaultCourse): ImportPdf =
        ContentPdfImport(
            resolver = context.contentResolver,
            course = course,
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
