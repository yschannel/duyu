package app.ferry.term

import app.ferry.reader.ReaderParagraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 读术语卡：同一时间只有一张卡在读，再点一个术语或关卡时取消前一次，旧结果不会盖住新卡。
 * 出处取本文档里该术语按阅读顺序第一次出现的绑定（本人 12/13 决定），从阅读页已读出的段落里找，不另查库。
 */
class TermCardLoader(
    private val scope: CoroutineScope,
    private val source: TermCardSource,
    private val publish: (TermCardState?) -> Unit
) {
    private var job: Job? = null

    fun open(termId: String, docTitle: String, paragraphs: () -> List<ReaderParagraph>) {
        job?.cancel()
        publish(TermCardState.Loading)
        job = scope.launch {
            val sense = source.term(termId)
            val card = sense?.let { TermCard(it, docTitle, firstOccurrence(paragraphs(), termId)) }
            publish(card?.let(TermCardState::Ready) ?: TermCardState.Missing)
        }
    }

    fun close() {
        job?.cancel()
        publish(null)
    }
}
