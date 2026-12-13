package app.ferry.importer

import app.ferry.core.domain.pdf.UnsupportedReason

/** 把选中的文件（content:// 地址）导入课程 [courseId]；生产实现见 ContentPdfImport。 */
fun interface ImportPdf {
    suspend fun import(uri: String, courseId: String): ImportOutcome
}

enum class ImportFailure { SCANNED, TOO_MANY_PAGES, ENCRYPTED, UNREADABLE, TOO_LARGE, READ_FAILED }

sealed interface ImportState {
    data object Idle : ImportState

    /** 正在读文件、解析、写入原文。 */
    data object Importing : ImportState

    data class Failed(val reason: ImportFailure) : ImportState

    /** 文档已可打开；界面跳到阅读页后发 [ImportIntent.Navigated]。 */
    data class Opened(val docId: String) : ImportState
}

sealed interface ImportIntent {
    /** 在课程主页选中了文件，导入当前课程 [courseId]（T-16a）。 */
    data class Picked(val uri: String, val courseId: String) : ImportIntent

    data object Dismiss : ImportIntent

    data object Navigated : ImportIntent
}

internal fun ImportOutcome.toState(): ImportState = when (this) {
    is ImportOutcome.Opened -> ImportState.Opened(docId)
    ImportOutcome.TooLarge -> ImportState.Failed(ImportFailure.TOO_LARGE)
    ImportOutcome.ReadFailed -> ImportState.Failed(ImportFailure.READ_FAILED)
    is ImportOutcome.Unsupported -> ImportState.Failed(
        when (reason) {
            UnsupportedReason.SCANNED -> ImportFailure.SCANNED
            UnsupportedReason.TOO_MANY_PAGES -> ImportFailure.TOO_MANY_PAGES
            UnsupportedReason.ENCRYPTED -> ImportFailure.ENCRYPTED
            UnsupportedReason.UNREADABLE -> ImportFailure.UNREADABLE
        }
    )
}

/** 测试与 UI 自动化用的节点标签。 */
object ImportTags {
    const val IMPORT_BUTTON = "import_pick_pdf"
    const val DISMISS = "import_dismiss"
}
