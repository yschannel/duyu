// 纯 Kotlin JVM 模块：Gradle 层面就不依赖 Android SDK（ADR-0003 D6）；只依赖 core:model
plugins {
    alias(libs.plugins.kotlin.jvm)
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
    implementation(project(":core:model"))
    testImplementation(libs.junit)
}

// AGENTS.md 第 3 节和 CI 用 testDebugUnitTest 跑单元测试；JVM 模块没有这个任务，
// 不补的话本模块的测试会被静默跳过
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "JVM 模块的 test 任务别名，让 testDebugUnitTest 也跑到本模块"
    dependsOn(tasks.named("test"))
}
