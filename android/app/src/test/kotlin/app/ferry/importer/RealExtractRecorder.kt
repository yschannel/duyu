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
    private val synthetic = System.getenv("FERRY_RECORD_SYNTHETIC") == "1"

    @Test
    fun recordOneBatch() {
        assumeTrue("未设置 FERRY_RECORD_PDF / FERRY_RECORD_TOKEN，跳过", pdf != null && token != null)
        val parse = PdfImporter(PdfTextExtractor(RuntimeEnvironment.getApplication()))
            .parse(File(pdf!!).readBytes(), docId = "record", courseId = "record")
        val segments = (parse.result as SegmentationResult.Parsed).segments
        record(pick(segments), "extract-real")
    }

    /**
     * 自拟特殊 Unicode 原文（T-15c）：解析器会把 PDF 里的连字展开，用 PDF 录不出带连字的请求，所以直接给原文。
     * 设置 FERRY_RECORD_SYNTHETIC=1 和 FERRY_RECORD_TOKEN 时运行，写到 `extract-real-unicode/`。
     */
    @Test
    fun recordSyntheticUnicodeBatch() {
        assumeTrue("未设置 FERRY_RECORD_SYNTHETIC / FERRY_RECORD_TOKEN，跳过", synthetic && token != null)
        val segments = SYNTHETIC_TEXTS.mapIndexed { i, text ->
            Segment("%016x".format(SYNTHETIC_ID_BASE + i), "record", i, "u/p$i", SegmentRole.BODY, text, 1, null, null)
        }
        record(segments, RealExtractResponseTest.UNICODE_DIR)
    }

    private fun record(segments: List<Segment>, dir: String) {
        val course = CourseSpace("record", "数据结构", Subject.CS, null, emptyList(), 0, 0L)
        val request = ExtractRequest(course.toContextDto(), segments.map { it.toExtractDto() })

        val http = OkHttpClient.Builder().readTimeout(READ_TIMEOUT_MINUTES, TimeUnit.MINUTES).build()
        val client = FerryApiClient(baseUrl.toHttpUrl(), tokenProvider = { token }, httpClient = http)
        val result = runBlocking { client.extractTerms(request) }
        check(result is ApiResult.Success) { "请求失败：$result" }

        val out = File("src/test/resources/$dir").apply { mkdirs() }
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
        const val SYNTHETIC_ID_BASE = 0x7e57_0000L

        /**
         * 自拟的数据结构句子，每段至少一种特殊字符：连字 ﬁ / ﬂ（U+FB01 / U+FB02）、组合字符（U+0308、U+0301）、
         * 补充平面字符（数学斜体 U+1D442 / U+1D45B、U+1F333），另有不换行空格。
         */
        val SYNTHETIC_TEXTS = listOf(
            "A \uFB01rst-in \uFB01rst-out queue is the simplest bu\uFB00er.",
            "The nai\u0308ve string matcher compares the pattern at every shift.",
            "Merge sort runs in \uD835\uDC42(\uD835\uDC5B log \uD835\uDC5B) time for \uD835\uDC5B keys.",
            "The max-\uFB02ow min-cut theorem relates maximum \uFB02ow to minimum cut capacity.",
            "Linear probing resolves colli\u0301sions; see the re\u0301sume\u0301 example.",
            "A red\u2013black tree \uD83C\uDF33 has height at most 2\u00B7log(n\u00A0+\u00A01)."
        )
    }
}
