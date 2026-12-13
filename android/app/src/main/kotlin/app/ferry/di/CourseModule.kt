package app.ferry.di

import android.content.Context
import app.ferry.core.database.FerryDatabase
import app.ferry.course.CourseHomeSource
import app.ferry.course.CourseRepository
import app.ferry.course.CreateCourse
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.UUID
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

/** 课程（T-16a）：新建课程与当前课程共用一个 [CourseRepository]，保证记住的 id 和库里的课程一致。 */
@Module
@InstallIn(SingletonComponent::class)
object CourseModule {
    @Provides
    @Singleton
    fun courseRepository(@ApplicationContext context: Context, db: FerryDatabase): CourseRepository = CourseRepository(
        prefs = context.getSharedPreferences(CourseRepository.PREFS_NAME, Context.MODE_PRIVATE),
        courses = db.courseSpaceDao(),
        documents = db.documentDao(),
        newId = { UUID.randomUUID().toString() },
        now = System::currentTimeMillis,
        io = Dispatchers.IO
    )

    @Provides
    fun courseHomeSource(repository: CourseRepository): CourseHomeSource = repository

    @Provides
    fun createCourse(repository: CourseRepository): CreateCourse = repository
}
