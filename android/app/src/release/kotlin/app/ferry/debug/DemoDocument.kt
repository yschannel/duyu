package app.ferry.debug

import app.ferry.core.database.FerryDatabase

/** release 构建不带示例文档：与 debug 源集同名同签名，始终返回 null。 */
object DemoDocument {
    const val EXTRA = "seed_demo"

    @Suppress("UnusedParameter", "FunctionOnlyReturningConstant")
    suspend fun seed(db: FerryDatabase): String? = null
}
