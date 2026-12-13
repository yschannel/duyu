package app.ferry.reader

import app.ferry.core.domain.translation.planTranslationRequests
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 对照模式（以及渐隐模式下显示译文的段落）按视口请求翻译（data-model.md 第 3 节、backend-api.md 第 3、5 节），由 [ReaderViewModel] 持有。
 *
 * - 从库里读出的段落是"底稿"；本类在底稿上叠一层本次会话的状态（等待中、无法翻译、暂时无法翻译、
 *   只在内存里的译文），按段落指纹记：底稿里段落的指纹变了，叠加层作废（不复用旧指纹下的结果）；
 * - 只有底稿是 Pending、且没有叠加状态的段落才会被请求；暂时无法翻译的段落等用户点重试；
 * - 请求中超过 [slowAfterMillis] 时 [slow] 为 true，界面显示等待提示和"取消"。
 *
 * 只在 ViewModel 的主线程上调用，不加锁。
 */
internal class TranslationScheduler(
    private val scope: CoroutineScope,
    private val translation: DocumentTranslation,
    private val docId: String,
    private val slowAfterMillis: Long,
    private val onChange: () -> Unit
) {
    private class Overlay(val fingerprint: String, val translation: ParagraphTranslation)

    private val overlays = mutableMapOf<String, Overlay>()
    private val running = mutableSetOf<Job>()
    private var slowTimer: Job? = null

    var slow: Boolean = false
        private set

    /** 底稿叠上本次会话的状态。底稿已是 Ready（已写入缓存并重读）时以底稿为准。 */
    fun apply(base: List<ReaderParagraph>): List<ReaderParagraph> = base.map { p ->
        val overlay = overlays[p.segmentId]?.takeIf { it.fingerprint == p.fingerprint }
        val keepBase = overlay == null || p.translation is ParagraphTranslation.Ready
        if (keepBase) p else p.copy(translation = checkNotNull(overlay).translation)
    }

    /** 按视口发出需要的请求；[wanted] 之外的段落不请求（渐隐模式下只请求显示译文的段落）。 */
    fun request(base: List<ReaderParagraph>, visible: Set<String>, wanted: (ReaderParagraph) -> Boolean = { true }) {
        dropStale(base)
        val needs = base.filter { it.needsRequest() && wanted(it) }.associateBy { it.segmentId }
        val plan = planTranslationRequests(base.map { it.segmentId }, needs.keys, visible)
        for (batch in plan) launchBatch(batch.mapNotNull { id -> needs[id] })
    }

    /** 用户点"取消"：取消所有请求，等待中的段落改为暂时无法翻译（可以重试）。 */
    fun cancelAll() {
        running.toList().forEach { it.cancel() }
    }

    /** 用户点"重试"：清掉暂时无法翻译的标记，下一次 [request] 会重发。无法翻译该段的不重发。 */
    fun clearUnavailable() {
        overlays.values.removeAll { it.translation == ParagraphTranslation.Unavailable }
    }

    private fun ReaderParagraph.needsRequest(): Boolean =
        translation == ParagraphTranslation.Pending && fingerprint != null && segmentId !in overlays

    private fun dropStale(base: List<ReaderParagraph>) {
        val current = base.associate { it.segmentId to it.fingerprint }
        overlays.entries.removeAll { (id, overlay) -> current[id] != overlay.fingerprint }
    }

    private fun launchBatch(batch: List<ReaderParagraph>) {
        val fingerprints = batch.associate { it.segmentId to checkNotNull(it.fingerprint) }
        fingerprints.forEach { (id, fp) -> overlays[id] = Overlay(fp, ParagraphTranslation.Waiting) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                translation.translate(docId, fingerprints.keys.toList()).collect { outcome ->
                    record(outcome, fingerprints)
                    onChange()
                }
            } finally {
                // 正常结束、出错或被取消：仍在等待的段落都改为暂时无法翻译，不会一直转圈
                fingerprints.forEach { (id, fp) -> settleIfWaiting(id, fp) }
            }
        }
        running += job
        job.invokeOnCompletion {
            running -= job
            updateSlow()
            onChange()
        }
        updateSlow()
        job.start()
    }

    private fun record(outcome: SegmentOutcome, fingerprints: Map<String, String>) {
        val requested = fingerprints[outcome.segmentId] ?: return
        val shown = when (outcome) {
            is SegmentOutcome.Translated -> if (outcome.fingerprint == requested) outcome.translation else null
            is SegmentOutcome.Blocked -> ParagraphTranslation.Blocked
            is SegmentOutcome.Unavailable -> ParagraphTranslation.Unavailable
        }
        if (shown != null && overlays[outcome.segmentId]?.fingerprint == requested) {
            overlays[outcome.segmentId] = Overlay(requested, shown)
        }
    }

    private fun settleIfWaiting(id: String, fingerprint: String) {
        val overlay = overlays[id] ?: return
        if (overlay.fingerprint == fingerprint && overlay.translation == ParagraphTranslation.Waiting) {
            overlays[id] = Overlay(fingerprint, ParagraphTranslation.Unavailable)
        }
    }

    private fun updateSlow() {
        if (running.isEmpty()) {
            slowTimer?.cancel()
            slowTimer = null
            slow = false
        } else if (slowTimer == null) {
            slowTimer = scope.launch {
                delay(slowAfterMillis)
                slow = true
                onChange()
            }
        }
    }
}
