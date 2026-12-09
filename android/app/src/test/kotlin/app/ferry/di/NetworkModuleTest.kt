package app.ferry.di

import org.junit.Assert.assertEquals
import org.junit.Test

/** local.properties 里的 `ferry.baseUrl`：结尾补 `/`，接口路径拼在 `.../v1/` 之后；空或非法时视为没配。 */
class NetworkModuleTest {
    @Test
    fun configuredBaseUrlIsNormalised() {
        val cases = mapOf(
            "http://10.0.2.2:8000/v1/" to "http://10.0.2.2:8000/v1/",
            "http://10.0.2.2:8000/v1" to "http://10.0.2.2:8000/v1/",
            "  https://api.example.test/v1  " to "https://api.example.test/v1/",
            "" to null,
            "   " to null,
            "not a url" to null,
            "ftp://example.test/v1/" to null
        )
        for ((raw, expected) in cases) {
            assertEquals("'$raw'", expected, NetworkModule.configuredBaseUrl(raw)?.toString())
        }
    }

    @Test
    fun endpointResolvesUnderV1() {
        val base = checkNotNull(NetworkModule.configuredBaseUrl("http://10.0.2.2:8000/v1"))
        assertEquals("http://10.0.2.2:8000/v1/terms/extract", base.resolve("terms/extract").toString())
    }
}
