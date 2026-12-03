pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ferry"

// 模块划分见 ADR-0003 D6：core/* 模块等到有代码的 issue 才建
include(":app")
include(":core:model")
include(":core:domain")
include(":core:database")
include(":core:designsystem")
include(":core:network")
