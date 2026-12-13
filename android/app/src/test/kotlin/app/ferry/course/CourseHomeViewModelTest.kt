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
import org.junit.Before
import org.junit.Test

/** 课程主页：没有当前课程时交给宿主显示新建课程页；有就显示课程名和本课文档，回到前台时刷新。 */
@OptIn(ExperimentalCoroutinesApi::class)
class CourseHomeViewModelTest {
    private var course: CourseSpace? = null
    private val docs = mutableMapOf<String, List<CourseDocument>>()

    private val source = object : CourseHomeSource {
        override suspend fun current(): CourseSpace? = course

        override suspend fun documents(courseId: String): List<CourseDocument> = docs[courseId].orEmpty()
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun cs(id: String, name: String) = CourseSpace(id, name, Subject.CS, null, emptyList(), 0, 0L)

    @Test
    fun noCurrentCourse() {
        assertEquals(CourseHomeState.NoCourse, CourseHomeViewModel(source).state.value)
    }

    @Test
    fun currentCourseWithItsDocuments() {
        course = cs("c-1", "数据结构")
        docs["c-1"] = listOf(CourseDocument("d-1", "Heaps", 12))

        val state = CourseHomeViewModel(source).state.value

        val expected = CourseHomeState.Ready("c-1", "数据结构", Subject.CS, listOf(CourseDocument("d-1", "Heaps", 12)))
        assertEquals(expected, state)
    }

    @Test
    fun refreshPicksUpNewCourseAndNewDocuments() {
        val vm = CourseHomeViewModel(source)
        course = cs("c-1", "数据结构")
        vm.onIntent(CourseHomeIntent.Refresh)
        assertEquals(CourseHomeState.Ready("c-1", "数据结构", Subject.CS, emptyList()), vm.state.value)

        docs["c-1"] = listOf(CourseDocument("d-2", "Trees", 3))
        vm.onIntent(CourseHomeIntent.Refresh)

        assertEquals(listOf("d-2"), (vm.state.value as CourseHomeState.Ready).documents.map { it.id })
    }

    /** 每次 current() 挂起在自己的闸门上，按测试指定的顺序放行。 */
    private class GatedSource : CourseHomeSource {
        val gates = mutableListOf<CompletableDeferred<CourseSpace?>>()

        override suspend fun current(): CourseSpace? = CompletableDeferred<CourseSpace?>().also { gates += it }.await()

        override suspend fun documents(courseId: String): List<CourseDocument> = emptyList()
    }

    @Test
    fun refreshOverlappingInitCancelsItSoAStaleResultCannotWin() {
        // init 的读取还没回来，onResume 又发了 Refresh；旧读取后回来也不能覆盖新结果
        val gated = GatedSource()
        val vm = CourseHomeViewModel(gated)
        vm.onIntent(CourseHomeIntent.Refresh)
        assertEquals(2, gated.gates.size)

        gated.gates[1].complete(cs("new", "编译原理"))
        gated.gates[0].complete(cs("old", "数据结构"))

        assertEquals("new", (vm.state.value as CourseHomeState.Ready).courseId)
    }

    @Test
    fun refreshOverlappingInitWinsEvenIfItReturnsFirst() {
        val gated = GatedSource()
        val vm = CourseHomeViewModel(gated)
        assertEquals(CourseHomeState.Loading, vm.state.value)
        vm.onIntent(CourseHomeIntent.Refresh)

        gated.gates[0].complete(cs("old", "数据结构"))
        assertEquals(CourseHomeState.Loading, vm.state.value)
        gated.gates[1].complete(null)

        assertEquals(CourseHomeState.NoCourse, vm.state.value)
    }
}
