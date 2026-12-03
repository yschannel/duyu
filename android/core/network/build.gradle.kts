// 纯 Kotlin JVM 模块（ADR-0003 D6）：网络层不依赖 Android SDK，单测直接在 JVM 上跑，不需要 Robolectric
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

// 黄金样例在仓库根的 docs/api/fixtures（后端契约测试与本模块共用，ADR-0003 D3），不复制进模块
val apiFixturesDir = rootDir.parentFile.resolve("docs/api/fixtures")

tasks.withType<Test>().configureEach {
    inputs.dir(apiFixturesDir).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("ferry.apiFixturesDir", apiFixturesDir.absolutePath)
}

// AGENTS.md 第 3 节和 CI 用 testDebugUnitTest 跑单元测试；JVM 模块没有这个任务，
// 不补的话本模块的测试会被静默跳过
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "JVM 模块的 test 任务别名，让 testDebugUnitTest 也跑到本模块"
    dependsOn(tasks.named("test"))
}
