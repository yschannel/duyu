package app.ferry.importer

import app.ferry.core.database.ExtractionWriter
import app.ferry.core.database.dao.CourseSpaceDao
import app.ferry.core.database.dao.DocumentDao
import app.ferry.core.database.mapping.toModel
import app.ferry.core.model.CourseSpace
import app.ferry.core.model.Segment
import app.ferry.core.network.ApiFailure
import app.ferry.core.network.ApiResult
import app.ferry.core.network.isOffline
import app.ferry.core.network.model.ExtractRequest
import app.ferry.core.network.model.ExtractResponse

/** `/v1/terms/extract` 的调用；生产实现是 FerryApiClient::extractTerms，测试里换成假后端。 */
fun interface TermExtractionApi {
    suspend fun extract(request: ExtractRequest): ApiResult<ExtractResponse>
}

/** 已提交 [done] 批，共 [total] 批（只算这次续跑要发的批次）。 */
data class AnalysisProgress(val done: Int, val total: Int)

/** 抽取失败的原因，按界面上要给的提示分类。 */
enum class AnalysisFailure {
    /** 网络断开或服务不可用（backend-api.md 第 5 节）：稍后重试。 */
    OFFLINE,

    /** 没有配置令牌或令牌无效。 */
    UNAUTHORIZED,

    /** 限流，本层重试用完后仍被限流：稍后重试。 */
    BUSY,

    /** 请求被拒或响应不合契约（含 surface 与原文不一致）：重试大概率得到同样结果。 */
    REJECTED
}

sealed interface AnalysisOutcome {
    /** 文档里已经没有未抽取的段落。 */
    data object Complete : AnalysisOutcome

    /** 某一批失败；之前提交的批次保留，失败的这批及之后的段落仍未抽取。 */
    data class Failed(val reason: AnalysisFailure) : AnalysisOutcome
}

/**
 * 术语抽取的续跑（data-model.md 第 6 节第 2–4 步）：取文档里 termsExtractedAt == null 的段落，按阅读顺序
 * 每批最多 [BATCH_SIZE] 段调用 `/v1/terms/extract`，每批结果经 ExtractionWriter 在一个事务里写入。
 * 某批失败就停下：已提交的批次不回滚，下次续跑只发未抽取的段落。幂等由 ExtractionWriter 的"已抽取就跳过"保证。
 */
class TermAnalyzer(
    private val documents: DocumentDao,
    private val courses: CourseSpaceDao,
    private val writer: ExtractionWriter,
    private val api: TermExtractionApi
) {
    suspend fun resume(docId: String, onProgress: suspend (AnalysisProgress) -> Unit = {}): AnalysisOutcome {
        val course = courseOf(docId) ?: return AnalysisOutcome.Failed(AnalysisFailure.REJECTED)
        return runBatches(course, writer.pendingSegments(docId).chunked(BATCH_SIZE), onProgress)
    }

    private suspend fun runBatches(
        course: CourseSpace,
        batches: List<List<Segment>>,
        onProgress: suspend (AnalysisProgress) -> Unit
    ): AnalysisOutcome {
        if (batches.isNotEmpty()) onProgress(AnalysisProgress(0, batches.size))
        for ((index, batch) in batches.withIndex()) {
            val failure = submit(course, batch)
            if (failure != null) return AnalysisOutcome.Failed(failure)
            onProgress(AnalysisProgress(index + 1, batches.size))
        }
        return AnalysisOutcome.Complete
    }

    private suspend fun courseOf(docId: String): CourseSpace? {
        val document = documents.get(docId) ?: return null
        return courses.get(document.courseId)?.toModel()
    }

    /** 发一批、写一批；成功返回 null。 */
    private suspend fun submit(course: CourseSpace, segments: List<Segment>): AnalysisFailure? {
        val request = ExtractRequest(course.toContextDto(), segments.map { it.toExtractDto() })
        return when (val result = api.extract(request)) {
            is ApiResult.Failure -> classify(result.failure)
            is ApiResult.Success -> write(course, segments, result.value)
        }
    }

    private suspend fun write(
        course: CourseSpace,
        segments: List<Segment>,
        response: ExtractResponse
    ): AnalysisFailure? {
        val batch = response.toBatch(course.id, segments.map { it.id }) ?: return AnalysisFailure.REJECTED
        return try {
            writer.submit(batch)
            null
        } catch (@Suppress("SwallowedException") e: IllegalArgumentException) {
            // 响应和原文对不上（偏移越界、surface 不一致、指向别的段落）：整批已回滚。
            // 异常消息可能带着原文片段，不往外传、不记日志（AGENTS.md 第 5 节隐私）
            AnalysisFailure.REJECTED
        }
    }

    private fun classify(failure: ApiFailure): AnalysisFailure = when {
        failure.isOffline -> AnalysisFailure.OFFLINE
        failure is ApiFailure.Unauthorized -> AnalysisFailure.UNAUTHORIZED
        failure is ApiFailure.RateLimited -> AnalysisFailure.BUSY
        else -> AnalysisFailure.REJECTED
    }

    companion object {
        /** backend-api.md 第 2 节：每次最多 40 个段落。 */
        const val BATCH_SIZE = 40
    }
}
