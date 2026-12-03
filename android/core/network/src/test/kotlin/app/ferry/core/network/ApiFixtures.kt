package app.ferry.core.network

import java.io.File

/** 读取仓库根 `docs/api/fixtures/` 下的黄金样例；目录由构建脚本通过系统属性传入。 */
object ApiFixtures {
    private val dir: File by lazy {
        val path = checkNotNull(System.getProperty("ferry.apiFixturesDir")) { "缺少系统属性 ferry.apiFixturesDir" }
        File(path).also { check(it.isDirectory) { "样例目录不存在：$it" } }
    }

    fun read(relativePath: String): String = dir.resolve(relativePath).readText(Charsets.UTF_8)
}
