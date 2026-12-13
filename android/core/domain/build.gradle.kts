// 纯 Kotlin JVM 模块：Gradle 层面就不依赖 Android SDK（ADR-0003 D6）；只依赖 core:model
plugins {
    alias(libs.plugins.kotlin.jvm)
    // Gradle 自带插件，不是第三方依赖；T-17 开工复述时本人同意，只用来证明渐隐策略行覆盖率 ≥ 90%
    jacoco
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

// 渐隐策略（高风险，AGENTS.md 第 6 节要求 ≥ 90%）的覆盖率：只统计 fade 包；本地手动跑，不挂进 check / CI
// ./gradlew :core:domain:jacocoTestReport :core:domain:jacocoTestCoverageVerification
val fadeClasses = sourceSets.main.get().output.classesDirs.asFileTree.matching {
    include("app/ferry/core/domain/fade/**")
}

// 插件默认给整个 test 任务挂 JaCoCo agent、插桩全部类；收窄到 fade 包，其余类照常加载（Codex 第 1 轮后续 5）
tasks.test {
    extensions.configure<JacocoTaskExtension> {
        includes = listOf("app.ferry.core.domain.fade.*")
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    classDirectories.setFrom(fadeClasses)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(fadeClasses)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                minimum = "0.90".toBigDecimal()
            }
        }
    }
}
