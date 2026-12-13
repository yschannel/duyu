package app.ferry.course

import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Subject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** F1 必做：课程名必填（去掉首尾空白后不能为空）、学科二选一；保存成功后交给宿主进入课程主页。 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewCourseViewModelTest {
    private val created = mutableListOf<Pair<String, Subject>>()
    private var result = CompletableDeferred<CourseSpace?>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = NewCourseViewModel(
        CreateCourse { name, subject ->
            created += name to subject
            result.await()
        }
    )

    private fun course(id: String) = CourseSpace(id, "x", Subject.CS, null, emptyList(), 0, 0L)

    private fun NewCourseViewModel.fill(name: String, subject: Subject?) {
        onIntent(NewCourseIntent.NameChanged(name))
        if (subject != null) onIntent(NewCourseIntent.SubjectChosen(subject))
    }

    @Test
    fun invalidInputIsRejectedWithoutSaving() {
        // 表驱动：名称去掉首尾空白后为空、学科没选，各自报对应的错误
        val cases = listOf(
            Triple("", Subject.CS, setOf(NewCourseError.NAME_BLANK)),
            Triple(" \t\n　 ", Subject.OTHER, setOf(NewCourseError.NAME_BLANK)),
            Triple("数据结构", null, setOf(NewCourseError.SUBJECT_MISSING)),
            Triple("  ", null, setOf(NewCourseError.NAME_BLANK, NewCourseError.SUBJECT_MISSING))
        )
        for ((name, subject, errors) in cases) {
            val vm = viewModel()
            vm.fill(name, subject)

            vm.onIntent(NewCourseIntent.Save)

            assertEquals("name=[$name] subject=$subject", errors, vm.state.value.errors)
            assertNull(vm.state.value.createdCourseId)
        }
        assertEquals(emptyList<Any>(), created)
    }

    @Test
    fun validInputSavesTrimmedNameAndOpensTheCourse() {
        val vm = viewModel()
        vm.fill("  数据结构 \n", Subject.CS)

        vm.onIntent(NewCourseIntent.Save)
        assertEquals(true, vm.state.value.saving)
        result.complete(course("c-1"))

        assertEquals(listOf("数据结构" to Subject.CS), created)
        assertEquals("c-1", vm.state.value.createdCourseId)
        assertEquals(false, vm.state.value.saving)
    }

    @Test
    fun secondSaveWhileSavingIsIgnored() {
        val vm = viewModel()
        vm.fill("OS", Subject.OTHER)

        vm.onIntent(NewCourseIntent.Save)
        vm.onIntent(NewCourseIntent.Save)

        assertEquals(1, created.size)
    }

    @Test
    fun editingClearsTheMatchingErrorOnly() {
        val vm = viewModel()
        vm.onIntent(NewCourseIntent.Save)
        assertEquals(setOf(NewCourseError.NAME_BLANK, NewCourseError.SUBJECT_MISSING), vm.state.value.errors)

        vm.onIntent(NewCourseIntent.NameChanged("x"))
        assertEquals(setOf(NewCourseError.SUBJECT_MISSING), vm.state.value.errors)

        vm.onIntent(NewCourseIntent.SubjectChosen(Subject.OTHER))
        assertEquals(emptySet<NewCourseError>(), vm.state.value.errors)
    }

    @Test
    fun failedSaveIsShownAndCanBeRetried() {
        val vm = viewModel()
        vm.fill("数据结构", Subject.CS)
        // CompletableDeferred<T?>(null) 会匹配到 (parent: Job?) 重载、得到没完成的 Deferred
        result = CompletableDeferred<CourseSpace?>().apply { complete(null) }

        vm.onIntent(NewCourseIntent.Save)
        assertEquals(setOf(NewCourseError.SAVE_FAILED), vm.state.value.errors)
        assertEquals(false, vm.state.value.saving)
        assertNull(vm.state.value.createdCourseId)

        result = CompletableDeferred(course("c-1"))
        vm.onIntent(NewCourseIntent.Save)
        assertEquals("c-1", vm.state.value.createdCourseId)
        assertEquals(emptySet<NewCourseError>(), vm.state.value.errors)
        assertEquals(2, created.size)
    }

    @Test
    fun navigatedResetsTheForm() {
        result = CompletableDeferred(course("c-1"))
        val vm = viewModel()
        vm.fill("数据结构", Subject.CS)
        vm.onIntent(NewCourseIntent.Save)

        vm.onIntent(NewCourseIntent.Navigated)

        assertEquals(NewCourseState(), vm.state.value)
    }
}
