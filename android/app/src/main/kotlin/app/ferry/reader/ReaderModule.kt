package app.ferry.reader

import app.ferry.term.DaoTermCardSource
import app.ferry.term.TermCardSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent

@Module
@InstallIn(ViewModelComponent::class)
abstract class ReaderModule {
    @Binds
    abstract fun readerSource(impl: DaoReaderSource): ReaderSource

    @Binds
    abstract fun termCardSource(impl: DaoTermCardSource): TermCardSource
}
