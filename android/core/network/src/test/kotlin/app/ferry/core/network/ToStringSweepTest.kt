package app.ferry.core.network

import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.TypeVariable
import java.lang.reflect.WildcardType
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 脱敏规则的兜底扫描（T-15a 审查第 2 轮引入，T-15c 加固）。
 *
 * 找出 core/network 里所有 data class，每个字符串字段填一个独有的哨兵值，断言 toString 里不出现它——
 * 除非该字段在 [printable] 白名单里（按"类名.字段名"限定）。
 * - 哨兵值由一个私用区字符（U+E000 起）重复组成，toString 里出现**一个**这样的字符就算泄漏：截断打印也能查出；
 * - 字段名靠"字段值与哨兵是同一个对象"认出，不依赖 `declaredFields` 的顺序；
 * - 参数是接口（[ApiFailure] 等）或泛型（`ApiResult.Success.value`）时，对模块里每个能放进去的类各构造一次：
 *   纯包装类（如 `ApiResult.Failure`）也会被递归检查。
 * 新增的类会被自动扫到：漏了脱敏就红。
 */
class ToStringSweepTest {
    /** Redaction.kt 允许原样打印的字段：标识、模型元数据、客户端按枚举名生成的请求字段、异常类名。 */
    private val printable = setOf(
        "ExtractSegmentDto.id", "ExtractSegmentDto.role",
        "TranslateSegmentDto.id", "TranslateSegmentDto.role",
        "CourseContextDto.subject", "TranslateRequest.targetLang",
        "BindingDto.termId",
        "ExtractResponse.modelId", "ExtractResponse.promptVersion",
        "OccurrenceDto.segmentId",
        "SegmentResultDto.segmentId", "SegmentResultDto.modelId", "SegmentResultDto.promptVersion",
        "TermUsageDto.termId",
        "SegmentErrorDto.segmentId", "TranslateEvent\$SegmentError.segmentId", "TranslateEvent\$Malformed.segmentId",
        "ApiFailure\$Network.reason"
    )

    /** 不扫描的类（完整类名）：持有 OkHttp Response 的内部包装（不打印），没有字符串字段的配置类。 */
    private val skipped = setOf(
        "app.ferry.core.network.FerryApiClient\$Opened\$Ok",
        "app.ferry.core.network.RetryPolicy"
    )

    private val classes: List<Class<*>> by lazy { networkClasses().filter { it.name !in skipped } }

    /** 哨兵字符 → "类名.字段名"。 */
    private val owners = mutableMapOf<Char, String>()
    private var next = SENTINEL_BASE

    @Test
    fun `所有类的 toString 都不原样输出白名单以外的字符串字段，截断打印也不行`() {
        val leaks = mutableListOf<String>()
        var checked = 0
        for (cls in classes) {
            for (variant in 0 until variantsOf(cls)) {
                val rendered = build(cls, variant).toString()
                val leaked = rendered.filter { it in owners }.map { owners.getValue(it) }.toSet()
                leaks += leaked.filter { it !in printable }.map { "$it <- ${cls.name}#$variant" }
                checked++
            }
        }
        assertTrue("扫描到的实例太少（$checked），检查类目录是否找对", checked >= MIN_INSTANCES)
        if (leaks.isNotEmpty()) fail("toString 原样输出了自由字符串：\n" + leaks.distinct().joinToString("\n"))
    }

    @Test
    fun `白名单里的每一项都对应真实存在的类和字段`() {
        val known = classes.flatMap { cls ->
            cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { "${shortName(cls)}.${it.name}" }
        }.toSet()
        assertTrue("白名单有失效项：${printable - known}", known.containsAll(printable))
    }

    @Test
    fun `截断打印也能查出：只打印前几个字符同样算泄漏`() {
        val sentinel = sentinelFor("Probe.field")
        val truncated = "Probe(field=${sentinel.take(2)}...)"
        assertTrue(truncated.any { it in owners })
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
            .sortedBy { it.name }
            .toList()
    }

    private fun shortName(cls: Class<*>): String = cls.name.substringAfterLast('.')

    private fun primaryConstructor(cls: Class<*>): Constructor<*> =
        cls.declaredConstructors.filter { !it.isSynthetic }.maxByOrNull { it.parameterCount }
            ?: error("没有构造器：${cls.name}")

    /** 能放进 [type] 的具体类（接口、Object 时可能有多个）。 */
    private fun implementations(type: Class<*>): List<Class<*>> = classes.filter { type.isAssignableFrom(it) }

    private fun isPolymorphic(raw: Class<*>): Boolean = raw.isInterface || raw == Any::class.java

    /** 一个类要构造几种实例：取各参数里多态类型可选实现数的最大值。 */
    private fun variantsOf(cls: Class<*>): Int = primaryConstructor(cls).parameterTypes
        .filter { isPolymorphic(it) }
        .maxOfOrNull { implementations(it).size }
        ?.coerceAtLeast(1) ?: 1

    /** 正在构造的类：多态参数不再选它们，免得 `ApiResult.Success(ApiResult.Success(...))` 无限递归。 */
    private val building = ArrayDeque<Class<*>>()

    private fun build(cls: Class<*>, variant: Int): Any {
        building.addLast(cls)
        try {
            return construct(cls, variant)
        } finally {
            building.removeLast()
        }
    }

    private fun construct(cls: Class<*>, variant: Int): Any {
        val ctor = primaryConstructor(cls).apply { isAccessible = true }
        val args = ctor.genericParameterTypes.map { valueFor(it, variant) }
        val instance = ctor.newInstance(*args.toTypedArray())
        attribute(cls, instance, args)
        return instance
    }

    /** 按值的同一性认出每个哨兵属于哪个字段（与字段声明顺序无关）。 */
    private fun attribute(cls: Class<*>, instance: Any, args: List<Any?>) {
        val sentinels = args.flatMap { if (it is List<*>) it else listOf(it) }.filterIsInstance<String>()
        for (field in cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }) {
            field.isAccessible = true
            val value = field.get(instance)
            val held = if (value is List<*>) value else listOf(value)
            for (s in sentinels) {
                if (held.any { it === s }) owners[s.first()] = "${shortName(cls)}.${field.name}"
            }
        }
    }

    private fun sentinelFor(owner: String): String {
        val c = next++
        owners[c] = owner
        return c.toString().repeat(SENTINEL_LENGTH)
    }

    private fun valueFor(type: Type, variant: Int): Any? {
        val raw = when (type) {
            is ParameterizedType -> type.rawType as Class<*>
            is TypeVariable<*> -> Any::class.java // 泛型参数（ApiResult.Success.value）按 Object 处理
            else -> type.upper() as Class<*>
        }
        return when {
            raw == String::class.java -> sentinelFor("?") // 构造后由 attribute 改写成真实字段名
            raw in SCALARS -> SCALARS.getValue(raw)
            raw == List::class.java -> listOf(
                valueFor((type as ParameterizedType).actualTypeArguments[0].upper(), variant)
            )
            isPolymorphic(raw) -> implementations(raw).filter { it !in building }
                .let { build(it[variant % it.size], variant) }
            else -> build(raw, variant)
        }
    }

    private fun Type.upper(): Type = (this as? WildcardType)?.upperBounds?.first() ?: this

    private companion object {
        const val SENTINEL_BASE = '\uE000'
        const val SENTINEL_LENGTH = 8
        const val MIN_INSTANCES = 40

        /** 数字和布尔字段填的值（基本类型和装箱类型都认）。 */
        val SCALARS: Map<Class<*>?, Any> = listOf(1, 1L, 0.5, true).flatMap { v ->
            listOf(v.javaClass to v, v::class.javaPrimitiveType to v)
        }.toMap()
    }
}
