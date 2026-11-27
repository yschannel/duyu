import io.gitlab.arturbosch.detekt.Detekt

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

val MAX_FILE_LINES = 400

// 文件长度上限 400 行（AGENTS.md 第 6 节）：按物理行数计（含空行和注释）。
// detekt 没有对应的内置规则，用这个任务补上；源码和手写的 Gradle 脚本都算
fun Project.registerFileLengthCheck(name: String, sources: FileTree) = tasks.register(name) {
    group = "verification"
    description = "Kotlin 源文件或 Gradle 脚本超过 $MAX_FILE_LINES 行时失败"
    inputs.files(sources)
    doLast {
        val tooLong = sources.files
            .map { it to it.readLines().size }
            .filter { (_, lines) -> lines > MAX_FILE_LINES }
        if (tooLong.isNotEmpty()) {
            val report = tooLong.joinToString("\n") { (file, lines) ->
                "  ${file.relativeTo(rootDir)}: $lines 行"
            }
            throw GradleException("文件超过 $MAX_FILE_LINES 行上限：\n$report")
        }
    }
}

// 根工程的 settings.gradle.kts、build.gradle.kts 不属于任何子模块，单独检查
val rootFileLength = registerFileLengthCheck("rootFileLength", fileTree(rootDir) { include("*.kts") })

// ktlint 和 detekt 对每个模块统一生效：后续新建的 core/* 模块自动继承
subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        // 整个 src：以后新增的源集（debug、androidTest、testFixtures 等）也在检查范围内
        source.setFrom("src")
    }

    val detektFileLength = registerFileLengthCheck(
        "detektFileLength",
        fileTree(projectDir) { include("src/**/*.kt", "src/**/*.kts", "*.kts") },
    )

    tasks.withType<Detekt>().configureEach {
        jvmTarget = "17"
    }
    // finalizedBy：detekt 自身失败时文件长度检查照样执行，两类问题一次报全
    tasks.named("detekt") { finalizedBy(detektFileLength, rootFileLength) }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(detektFileLength, rootFileLength) }

    // detekt 1.23.8 用内嵌的 Kotlin 2.0.21 运行；Kotlin Gradle 插件会把 detekt 配置里的
    // Kotlin 依赖对齐到项目的 Kotlin 版本，导致 detekt 启动失败，这里固定回去
    val detektKotlin = rootProject.extensions
        .getByType<VersionCatalogsExtension>()
        .named("libs")
        .findVersion("detektKotlin")
        .get()
        .requiredVersion
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(detektKotlin)
            }
        }
    }
}
