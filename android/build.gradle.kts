import io.gitlab.arturbosch.detekt.Detekt

val MAX_FILE_LINES = 400

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

// ktlint 和 detekt 对每个模块统一生效：后续新建的 core/* 模块自动继承
subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        source.setFrom("src/main/kotlin", "src/test/kotlin", "src/main/java", "src/test/java")
    }

    // 文件长度上限 400 行（AGENTS.md 第 6 节）；detekt 没有对应的内置规则，用这个任务补上
    val detektFileLength = tasks.register("detektFileLength") {
        group = "verification"
        description = "Kotlin 源文件超过 $MAX_FILE_LINES 行时失败"
        val sources = fileTree("src") { include("**/*.kt", "**/*.kts") }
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

    tasks.withType<Detekt>().configureEach {
        jvmTarget = "17"
    }
    // finalizedBy：detekt 自身失败时文件长度检查照样执行，两类问题一次报全
    tasks.named("detekt") { finalizedBy(detektFileLength) }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(detektFileLength) }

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
