package app.ferry.core.network.model

/**
 * 模型 toString 的统一规则（AGENTS.md 第 5 节隐私：日志不记录用户原文）：
 *
 * 只原样打印标识（id、segment_id、term_id）、契约里的封闭枚举码（role、authority、kind、code、subject、
 * target_lang）、模型元数据（model_id、prompt_version）和数字、布尔；**其余字符串一律只给长度**——
 * 原文、译文、术语、释义、疑点说明、课程信息都可能含用户内容，嵌套在多深都一样。
 *
 * 诊断规则（T-14 / T-15）：服务端或模型给出的自由字符串——`subject_tag`、BadRequest 的 message、
 * 契约外事件的 type——即使看起来像代码，也只给长度：它们可能回显用户原文，而短值或部分打印都查不出来。
 *
 * 封闭枚举码也是服务端给的字符串：只有在契约列出的取值（[ContractCodes]）里才原样打印，
 * 契约外的值（错误码、authority、疑点 kind 等）同样只给长度（T-15a 审查）。
 *
 * 新增字段时默认按"不打印"处理；`ToStringRedactionTest` 用全部黄金样例做等长替换，检查这条规则。
 */
internal fun redacted(text: String): String = "<${text.length} chars>"

/** 契约码：在 [known] 里就原样打印，否则只给长度；null 照打。 */
internal fun contractCode(value: String?, known: Set<String>): String =
    if (value == null || value in known) value.toString() else redacted(value)

/**
 * backend-api.md 列出的封闭取值，只用于决定 toString 能不能原样打印；
 * 与 core/model 枚举的一致性由 app 模块的测试核对（core/network 不依赖 core/model）。
 */
object ContractCodes {
    val ERROR_CODES = setOf("BAD_REQUEST", "UNAUTHORIZED", "CONTENT_BLOCKED", "RATE_LIMITED", "UPSTREAM_UNAVAILABLE")
    val AUTHORITIES = setOf("PERSONAL", "COURSE", "STANDARD", "MODEL")
    val SUSPECT_KINDS = setOf(
        "LOW_CONFIDENCE_TERM",
        "TERM_MISMATCH",
        "NUMBER",
        "UNIT",
        "NEGATION",
        "MODAL",
        "COMPARISON",
        "FORMULA_ALTERED"
    )
}

internal fun redacted(texts: List<String>): String = "<${texts.size} items>"
