package app.ferry.core.network

import kotlinx.serialization.json.Json

/**
 * 网络层统一的 JSON 配置。
 *
 * - `ignoreUnknownKeys`：服务端以后加字段时，旧客户端照常解析；
 * - `explicitNulls`、`encodeDefaults` 保持默认：可空字段（如 `target_start`）照样写出 `null`，与样例一致。
 */
val FerryJson: Json = Json {
    ignoreUnknownKeys = true
}
