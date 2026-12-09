package app.ferry.importer

import app.ferry.core.domain.pdf.SegmentationResult
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Segment
import app.ferry.core.model.SegmentRole
import app.ferry.core.model.Subject
import app.ferry.core.network.ApiResult
import app.ferry.core.network.FerryApiClient
import app.ferry.core.network.FerryJson
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 录制一份真实的 `/v1/terms/extract` 响应，平时跳过：只有设置了环境变量才运行（本人在自己的终端里跑，令牌不经过 agent）。
 * - FERRY_RECORD_PDF：一章教材 PDF（ODS，CC BY 许可）
 * - FERRY_RECORD_TOKEN：内测令牌（`DUYU_BETA_TOKENS` 里的一个）
 * - FERRY_RECORD_BASE_URL：可选，默认 `http://127.0.0.1:8000/v1/`（本机 `docker compose up`）
 * 用本项目自己的解析器切段，挑一批（最多 40 段）发出去：优先含非 ASCII 字符（组合字符、补充平面字符等）的正文段，
 * 不够再按阅读顺序补。请求和响应写到 `src/test/resources/extract-real/`，由 [RealExtractResponseTest] 核对。
 */
@RunWith(RobolectricTestRunner::class)
class RealExtractRecorder {
    private val pdf = System.getenv("FERRY_RECORD_PDF")
    private val token = System.getenv("FERRY_RECORD_TOKEN")
    private val baseUrl = System.getenv("FERRY_RECORD_BASE_URL") ?: "http://127.0.0.1:8000/v1/"

    @Test
    fun recordOneBatch() {
        assumeTrue("未设置 FERRY_RECORD_PDF / FERRY_RECORD_TOKEN，跳过", pdf != null && token != null)
        val parse = PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication()))
            .parse(File(pdf!!).readBytes(), docId = "record", courseId = "record")
        val segments = (parse.result as SegmentationResult.Parsed).segments
        val course = CourseSpace("record", "数据结构", Subject.CS, null, emptyList(), 0, 0L)
        val request = ExtractRequest(course.toContextDto(), pick(segments).map { it.toExtractDto() })

        val http = OkHttpClient.Builder().readTimeout(READ_TIMEOUT_MINUTES, TimeUnit.MINUTES).build()
        val client = FerryApiClient(baseUrl.toHttpUrl(), tokenProvider = { token }, httpClient = http)
        val result = runBlocking { client.extractTerms(request) }
        check(result is ApiResult.Success) { "请求失败：$result" }

        val out = File("src/test/resources/extract-real").apply { mkdirs() }
        out.resolve("request.json").writeText(FerryJson.encodeToString(ExtractRequest.serializer(), request))
        out.resolve("response.json").writeText(FerryJson.encodeToString(ExtractResponse.serializer(), result.value))
        // 只打印计数，不打印原文和术语
        println("录制完成：${request.segments.size} 段，${result.value.terms.size} 个术语 → ${out.absolutePath}")
    }

    private fun pick(segments: List<Segment>): List<Segment> {
        val text = segments.filter { it.role !in SKIPPED && it.text.length >= MIN_CHARS }
        val special = text.filter { s -> s.text.any { it.code > ASCII_MAX } }
        return (special + text).distinctBy { it.id }.take(TermAnalyzer.BATCH_SIZE).sortedBy { it.order }
    }

    private companion object {
        val SKIPPED = setOf(SegmentRole.CODE, SegmentRole.FORMULA)
        const val MIN_CHARS = 40
        const val ASCII_MAX = 0x7F
        const val READ_TIMEOUT_MINUTES = 11L
    }
}
