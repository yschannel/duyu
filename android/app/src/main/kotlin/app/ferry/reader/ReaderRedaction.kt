package app.ferry.reader

/*
 * reader 包里持有原文、译文、术语译名的类型，toString 只给长度和条数（AGENTS.md 第 5 节：日志不记录用户原文全文）。
 * 格式与 core/network 的 Redaction.kt 一致；那里是 internal，app 模块用不到，所以这里单独一份。
 */

internal fun redacted(text: String): String = "<${text.length} chars>"

internal fun redacted(items: List<*>): String = "<${items.size} items>"
