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
 * 新增字段时默认按"不打印"处理；`ToStringRedactionTest` 用全部黄金样例做等长替换，检查这条规则。
 */
internal fun redacted(text: String): String = "<${text.length} chars>"

internal fun redacted(texts: List<String>): String = "<${texts.size} items>"
