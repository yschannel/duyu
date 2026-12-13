package app.ferry.reader

/**
 * 阅读页的模式、锚点和滚动请求的记账（由 [ReaderViewModel] 持有，只在主线程上调用）。每个函数把旧状态变成新状态：
 *
 * - 切换模式、跳回出处都以锚点发出新的 [ScrollRequest]，序号只增不减（请求被消费后也继续递增）；
 * - 界面滚完回报 [ReaderIntent.ScrollHandled]，只消费同一个请求；文末放不到顶部时记住落点，
 *   读者自己滚动之前，这个落点不改锚点（来回切换锚点不会往前漂）；
 * - 进程重建后界面交还的模式（[ReaderIntent.RestoreMode]）只在读者还没在这个 ViewModel 里选过模式时生效。
 */
internal class ModeAnchor {
    private var modeChosen = false
    private var scrollSeq = 0
    private var pinnedTop: String? = null

    fun setMode(s: ReaderState, mode: ReaderMode): ReaderState {
        modeChosen = true
        if (s.mode == mode) return s
        pinnedTop = null
        val request = s.anchorSegmentId?.let { ScrollRequest(it, ++scrollSeq) }
        return s.copy(mode = mode, scrollRequest = request ?: s.scrollRequest)
    }

    fun restoreMode(s: ReaderState, mode: ReaderMode): ReaderState {
        if (modeChosen) return s
        modeChosen = true
        return s.copy(mode = mode)
    }

    /** 把 [segmentId] 滚到视口顶部，并以它为新的锚点（术语卡"跳回原句"）。 */
    fun jumpTo(s: ReaderState, segmentId: String): ReaderState {
        pinnedTop = null
        return s.copy(anchorSegmentId = segmentId, scrollRequest = ScrollRequest(segmentId, ++scrollSeq))
    }

    fun scrollHandled(s: ReaderState, intent: ReaderIntent.ScrollHandled): ReaderState {
        val target = intent.request.segmentId
        var next = s
        if (intent.landedTopSegmentId != null && intent.landedTopSegmentId != target) {
            pinnedTop = intent.landedTopSegmentId
            next = next.copy(anchorSegmentId = target)
        }
        return if (next.scrollRequest == intent.request) next.copy(scrollRequest = null) else next
    }

    /** 视口顶部变了：[known] 是文档里的段落 id。被钉住的落点不改锚点，其他位置照常跟随。 */
    fun viewport(s: ReaderState, top: String, known: Set<String>): ReaderState {
        if (top != pinnedTop) pinnedTop = null
        return if (top in known && pinnedTop == null) s.copy(anchorSegmentId = top) else s
    }
}
