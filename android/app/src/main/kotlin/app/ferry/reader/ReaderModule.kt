package app.ferry.reader

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent

@Module
@InstallIn(ViewModelComponent::class)
abstract class ReaderModule {
    @Binds
    abstract fun readerSource(impl: DaoReaderSource): ReaderSource
}
