package app.ferry.core.domain.translation

/** backend-api.md 第 3 节：`/v1/translate` 每次最多 20 个段落。 */
const val MAX_TRANSLATE_SEGMENTS = 20

/**
 * 把"需要翻译"的段落排成几次 `/v1/translate` 请求（backend-api.md 第 3 节、data-model.md 第 3 节）：
 *
 * 1. 视口内需要翻译的段落按阅读顺序先单独成批（超过 [maxPerRequest] 时切开），流式结果先到先显示；
 * 2. 预取窗口是视口之后紧挨着的 [maxPerRequest] 段（不论需不需要），其中需要翻译的成一批；
 *    窗口之外的段落滚动到时再请求。窗口按段落数固定，而不是"再找 20 个需要的"：否则每次滚动都会把预取
 *    往后推 20 段，相当于把整篇文档都请求了。
 *
 * [order] 是文档的全部段落 id（阅读顺序）；[needs] 是需要翻译的段落（已抽取术语、没有当前指纹下的译文、
 * 也没在请求中）——未抽取的段落不能放进来（data-model.md 第 3 节）；[visible] 是视口内的段落。
 * 视口为空时不发请求：界面还没布局出来时不预取。
 */
fun planTranslationRequests(
    order: List<String>,
    needs: Set<String>,
    visible: Set<String>,
    maxPerRequest: Int = MAX_TRANSLATE_SEGMENTS
): List<List<String>> {
    require(maxPerRequest > 0)
    val lastVisible = order.indexOfLast { it in visible }
    if (lastVisible < 0) return emptyList()
    val inViewport = order.filter { it in visible && it in needs }
    val windowEnd = minOf(order.size, lastVisible + 1 + maxPerRequest)
    val ahead = order.subList(lastVisible + 1, windowEnd).filter { it in needs }
    return inViewport.chunked(maxPerRequest) + listOfNotNull(ahead.takeIf { it.isNotEmpty() })
}
