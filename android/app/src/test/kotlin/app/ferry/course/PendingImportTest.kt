package app.ferry.course

import androidx.lifecycle.SavedStateHandle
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

/**
 * 选择文件的结果可能早于课程主页 Ready 送达（如进程在文件选择器期间被回收、Activity 重建后先收到结果）：
 * 先暂存在 SavedStateHandle，Ready 后再按当前课程发出导入请求，不能静默丢掉。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PendingImportTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val course = CourseSpace("c-1", "数据结构", Subject.CS, null, emptyList(), 0, 0L)
    private val gate = CompletableDeferred<CourseSpace?>()

    private val gated = object : CourseHomeSource {
        override suspend fun current(): CourseSpace? = gate.await()

        override suspend fun documents(courseId: String): List<CourseDocument> = emptyList()
    }

    @Test
    fun pickArrivingBeforeReadyIsHeldUntilReady() {
        val vm = CourseHomeViewModel(gated, SavedStateHandle())
        vm.onIntent(CourseHomeIntent.PdfPicked("content://doc/1"))
        assertNull(vm.pendingImport.value)

        gate.complete(course)

        assertEquals(ImportRequest("content://doc/1", "c-1"), vm.pendingImport.value)
    }

    @Test
    fun pickHeldAcrossProcessDeathIsRestoredFromSavedState() {
        val saved = SavedStateHandle()
        CourseHomeViewModel(gated, saved).onIntent(CourseHomeIntent.PdfPicked("content://doc/1"))

        // 进程被回收：新的 ViewModel 拿到同一份保存下来的状态
        val restored = CourseHomeViewModel(gated, SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        gate.complete(course)

        assertEquals(ImportRequest("content://doc/1", "c-1"), restored.pendingImport.value)
    }

    @Test
    fun pickWhileReadyIsRequestedAtOnce() {
        gate.complete(course)
        val vm = CourseHomeViewModel(gated, SavedStateHandle())
        vm.onIntent(CourseHomeIntent.PdfPicked("content://doc/2"))
        assertEquals(ImportRequest("content://doc/2", "c-1"), vm.pendingImport.value)
    }

    @Test
    fun startedImportIsClearedAndNotRequestedAgainAfterRefresh() {
        gate.complete(course)
        val saved = SavedStateHandle()
        val vm = CourseHomeViewModel(gated, saved)
        vm.onIntent(CourseHomeIntent.PdfPicked("content://doc/2"))

        vm.onIntent(CourseHomeIntent.ImportStarted)
        vm.onIntent(CourseHomeIntent.Refresh)

        assertNull(vm.pendingImport.value)
        assertEquals(emptySet<String>(), saved.keys())
    }

    @Test
    fun pickWithNoCourseIsDropped() {
        // 没有当前课程（如数据被清掉）：文件无处可去，丢掉，宿主显示新建课程页
        val saved = SavedStateHandle()
        val vm = CourseHomeViewModel(gated, saved)
        vm.onIntent(CourseHomeIntent.PdfPicked("content://doc/1"))
        gate.complete(null)

        assertEquals(CourseHomeState.NoCourse, vm.state.value)
        assertNull(vm.pendingImport.value)
        assertEquals(emptySet<String>(), saved.keys())
    }

    @Test
    fun requestToStringHidesTheUri() {
        // content:// 地址可能带文件名（用户的资料），日志里只给长度
        val a = ImportRequest("content://a/Heaps.pdf", "c-1").toString()
        val b = ImportRequest("content://a/Trees.pdf", "c-1").toString()
        assertEquals(a, b)
        assert("c-1" in a) { a }
    }
}
