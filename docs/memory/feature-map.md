# 功能地图

> 给 agent 看的"产品怎么走"：每个用户可见功能的入口、代码位置和验证方式。新增功能时补一行。

| 功能 | 入口（用户怎么到达） | 主要代码 | 怎么验证 |
|---|---|---|---|
| （暂无，T-16 起开始填写） | | | |
| 阅读页（原文 / 对照） | 暂无文档列表：`adb shell am start -S -n app.ferry/.MainActivity --es docId <文档 id>`（`-S` 先停掉旧实例，否则 extras 会被丢掉）；debug 构建用 `--ez seed_demo true` 代替 docId， 写入 300 段示例文档后打开 | `android/app/src/main/kotlin/app/ferry/reader/`、`core/designsystem/AiLabel.kt`、`core/domain/translation/BindingFingerprint.kt` | `./gradlew :app:testDebugUnitTest --tests "app.ferry.reader.*"`（含切换模式后视口顶部不变的 UI 测试）、`verifyRoborazziDebug`（`reader_*`、`ai_label_*`） |
| 导入 PDF（T-15a） | 启动 App（不带 docId）→ 占位页"导入 PDF" → 系统文件选择器选一章 PDF → 导入后打开阅读页；阅读页顶部显示术语分析进度，失败时可重试。需要在 `android/local.properties` 写 `ferry.baseUrl`（模拟器用 `http://10.0.2.2:8000/v1/`）和 `ferry.token`，只对 debug 构建生效 | `android/app/src/main/kotlin/app/ferry/importer/`（`DocumentImporter`、`TermAnalyzer`、`ContentPdfImport`、`DefaultCourse`、`ExtractionMapping`）、`app/.../di/NetworkModule.kt`、`ImportModule.kt`、`reader/AnalysisBanner.kt`、`core/network/http/RedactingLogInterceptor.kt` | `./gradlew :app:testDebugUnitTest --tests "app.ferry.importer.*"`、`:core:network:test`、`verifyRoborazziDebug`（`import_*`、`reader_analysis_*`）；真实响应核对见 `RealExtractRecorder` / `RealExtractResponseTest` |
| 对照模式翻译与译文缓存（T-15b） | 阅读页切到"对照"：视口内段落先请求、其后 20 段预取；译文到达即显示（经 AiLabel，带术语使用声明）；等待超过 15 秒顶部出现等待提示和"取消"；"暂时无法翻译"的段落可点"重试"；退出重进后有缓存的段落直接显示。需要 `local.properties` 的 `ferry.baseUrl` / `ferry.token`（同导入 PDF）；API 37 模拟器装好后先 `adb shell pm grant app.ferry android.permission.ACCESS_LOCAL_NETWORK`，否则连不上本机后端 | `android/app/src/main/kotlin/app/ferry/reader/`（`TranslationRepository`、`TranslationMapping`、`TranslationScheduler`、`TranslationSlowBanner`）、`di/TranslationModule.kt`、`core/domain/translation/TranslationPlan.kt`、`core/network/CallCancellation.kt` | `./gradlew :app:testDebugUnitTest --tests "app.ferry.reader.*"`、`:core:domain:test`、`:core:network:test --tests "*CancellationTest"`、`verifyRoborazziDebug`（`reader_translation_*`） |
