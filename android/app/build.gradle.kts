import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.ferry"
    // Compose BOM 2026.11.01 要求至少 37.1
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.ferry"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        // T-15a（本人 12/9 决定）：后端地址和内测令牌只在 debug 构建里从 local.properties 注入（该文件不进仓库）；
        // release 构建两项都是空串，客户端按"没有令牌"处理，不发请求
        debug {
            buildConfigField("String", "FERRY_BASE_URL", buildConfigString(localProperty("ferry.baseUrl")))
            buildConfigField("String", "FERRY_TOKEN", buildConfigString(localProperty("ferry.token")))
        }
        release {
            isMinifyEnabled = false
            buildConfigField("String", "FERRY_BASE_URL", "\"\"")
            buildConfigField("String", "FERRY_TOKEN", "\"\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Robolectric 需要合并后的资源，截图里才有真实的字符串和主题
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:database"))
    implementation(project(":core:designsystem"))
    // T-15a：调用后端；构造 FerryApiClient 要用到 OkHttp 的 HttpUrl / OkHttpClient（T-12 已同意的库，本人 12/9 放行）
    implementation(project(":core:network"))
    implementation(libs.okhttp)
    // FerryDatabase 继承 RoomDatabase：app 的 Hilt 模块建库要用到 Room 本身（与 core:database 同一版本，APK 里本来就有）
    implementation(libs.room.runtime)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // 只用来读文本层；BouncyCastle 只服务加密 PDF，排除后加密文件按"暂不支持"处理（T-10，本人 2026-12-01 决定）
    implementation(libs.pdfbox.android) {
        exclude(group = "org.bouncycastle")
    }

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    // T-11：ViewModel 测试和"切换模式后视口不变"的 Compose UI 测试（本人 2026-12-02 同意，只在测试里用）
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // T-15a：测试里解码录制的真实抽取响应（core:network 已用的库，只在测试里用）
    testImplementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

/** 读 android/local.properties 里的一项；文件或该项不存在时为空串。 */
fun localProperty(key: String): String {
    val file = rootProject.file("local.properties")
    if (!file.isFile) return ""
    val props = Properties().apply { file.inputStream().use { load(it) } }
    return props.getProperty(key, "").trim()
}

/** 写成 Java 字符串字面量；令牌只允许可见 ASCII，反斜杠和引号转义后不会破坏生成的代码。 */
fun buildConfigString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
