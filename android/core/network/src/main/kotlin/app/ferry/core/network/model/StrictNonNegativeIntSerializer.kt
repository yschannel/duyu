package app.ferry.core.network.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * 偏移和计数只接受 JSON 整数写法（与服务端 `strict=True` 的 `Offset` / `Count` 对齐）：
 * `1.0`、`1e1`、`"1"`、负数、超出 Int 范围都解析失败，不静默当成整数。
 */
object StrictNonNegativeIntSerializer : KSerializer<Int> {
    private val integerLiteral = Regex("0|[1-9][0-9]*")

    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("app.ferry.core.network.StrictNonNegativeInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("只支持从 JSON 解码")
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive
        val value = primitive
            ?.takeUnless { it.isString }
            ?.content
            ?.takeIf { integerLiteral.matches(it) }
            ?.toIntOrNull()
        return value ?: throw SerializationException("应为非负整数，实际不是整数写法")
    }

    override fun serialize(encoder: Encoder, value: Int) {
        require(value >= 0) { "偏移和计数不能为负" }
        encoder.encodeInt(value)
    }
}
