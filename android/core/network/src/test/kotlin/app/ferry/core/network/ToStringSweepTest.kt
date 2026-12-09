package app.ferry.core.network

import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 脱敏规则的兜底扫描（T-15a 审查第 2 轮：同一类遗漏两轮，改为扫描而不是逐个类补用例）。
 *
 * 找出 core/network 里所有带公开构造器的类，每个字符串参数填一个不同的哨兵值（嵌套的 DTO、列表、
 * [ApiFailure] 递归构造），断言 toString 里不出现任何哨兵值——除非该字段在 [PRINTABLE] 白名单里。
 * 哨兵值不在任何契约码表里，所以错误码、authority、kind、type 这类"看起来像枚举"的字段也必须只给长度。
 * 新增的类会被自动扫到：漏了脱敏就红。
 */
class ToStringSweepTest {
    /** Redaction.kt 允许原样打印的字段：标识、模型元数据、客户端自己按枚举名生成的请求字段、异常类名。 */
    private val printable = setOf(
        "id", "segmentId", "termId", "modelId", "promptVersion", "role", "subject", "targetLang", "reason"
    )

    /** 不扫描的类：持有 OkHttp Response 的内部包装（不打印），和没有字符串字段的配置类。 */
    private val skipped = setOf("Opened\$Ok", "RetryPolicy")

    private var counter = 0
    private val leaks = mutableListOf<String>()

    @Test
    fun `所有类的 toString 都不原样输出白名单以外的字符串字段`() {
        val constructors = networkClasses()
            .filter { cls -> skipped.none { cls.name.endsWith(it) } }
            .mapNotNull { primaryConstructor(it) }
            .filter { ctor -> ctor.parameterTypes.any { it == String::class.java || it == List::class.java } }
        var checked = 0
        for (ctor in constructors) {
            val cls = ctor.declaringClass
            val sentinels = mutableMapOf<String, String>()
            val instance = build(ctor, sentinels)
            val rendered = instance.toString()
            for ((value, field) in sentinels) {
                if (field !in printable && rendered.contains(value)) leaks += "${cls.name}.$field → $rendered"
            }
            checked++
        }
        assertTrue("扫描到的类太少（$checked），检查类目录是否找对", checked >= MIN_CLASSES)
        if (leaks.isNotEmpty()) fail("toString 原样输出了自由字符串：\n" + leaks.joinToString("\n"))
    }

    private fun networkClasses(): List<Class<*>> {
        val root = File(ApiFailure::class.java.protectionDomain.codeSource.location.toURI())
        val pkg = File(root, "app/ferry/core/network")
        return pkg.walkTopDown()
            .filter { it.isFile && it.extension == "class" }
            .map { it.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .map { Class.forName(it) }
            .filter { !it.isInterface && !Modifier.isAbstract(it.modifiers) && !it.isSynthetic }
            .filter { cls -> cls.declaredMethods.any { it.name == "component1" } }
            .toList()
    }

    private fun primaryConstructor(cls: Class<*>): Constructor<*>? =
        cls.declaredConstructors.filter { !it.isSynthetic }.maxByOrNull { it.parameterCount }

    /** 按构造器参数顺序取字段名（Kotlin data class 的实例字段与主构造器参数同序）。 */
    private fun fieldNames(cls: Class<*>): List<String> =
        cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }

    private fun build(ctor: Constructor<*>, sentinels: MutableMap<String, String>): Any {
        ctor.isAccessible = true
        val names = fieldNames(ctor.declaringClass)
        val args = ctor.genericParameterTypes.mapIndexed { i, type ->
            valueFor(type, names.getOrElse(i) { "?" }, sentinels)
        }
        return ctor.newInstance(*args.toTypedArray())
    }

    private fun valueFor(type: Type, field: String, sentinels: MutableMap<String, String>): Any? {
        val raw = (type as? ParameterizedType)?.rawType ?: type
        return when (raw) {
            String::class.java -> "QZX${counter++}SENTINEL".also { sentinels[it] = field }
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> 1
            Long::class.javaPrimitiveType, Long::class.javaObjectType -> 1L
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> 0.5
            Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> true
            List::class.java -> listOf(
                valueFor((type as ParameterizedType).actualTypeArguments[0].upper(), field, sentinels)
            )
            ApiFailure::class.java -> ApiFailure.Unexpected(400, "QZX${counter++}SENTINEL").also {
                sentinels["QZX${counter - 1}SENTINEL"] =
                    "code"
            }
            Any::class.java -> valueFor(String::class.java, field, sentinels)
            else -> build(primaryConstructor(raw as Class<*>) ?: error("构造不了 $raw"), sentinels)
        }
    }

    private fun Type.upper(): Type = (this as? java.lang.reflect.WildcardType)?.upperBounds?.first() ?: this

    private companion object {
        const val MIN_CLASSES = 15
    }
}
