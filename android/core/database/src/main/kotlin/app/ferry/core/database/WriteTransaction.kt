package app.ferry.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction

/** 声明了延迟外键（DEFERRABLE INITIALLY DEFERRED）的表；新增延迟外键时必须加到这里（有测试对照 schema）。 */
internal val DEFERRED_FK_TABLES = listOf("term", "sense", "term_binding")

/**
 * 跨表写入的唯一事务入口（data-model.md 第 6 节"事务入口"）：内部用 withTransaction，
 * 并在提交前对 [DEFERRED_FK_TABLES] 执行 `PRAGMA foreign_key_check`。
 *
 * 为什么要提前检查：延迟外键的违规在 COMMIT 时才报错，而 SQLite 的 COMMIT 失败后事务**仍然开着**，
 * Android 的 endTransaction 抛异常后也不补 ROLLBACK，写了一半的数据会留在连接上
 * （ForeignKeyTest.failedCommitLeavesTransactionOpen 复现了这一点）。在事务块里抛出异常，
 * Room 会正常回滚，什么都不留下。
 */
suspend fun <R> FerryDatabase.writeTransaction(block: suspend () -> R): R = withTransaction {
    val result = block()
    checkDeferredForeignKeys()
    result
}

private fun FerryDatabase.checkDeferredForeignKeys() {
    val connection = openHelper.writableDatabase
    for (table in DEFERRED_FK_TABLES) {
        connection.query("PRAGMA foreign_key_check(`$table`)").use { cursor ->
            if (cursor.moveToFirst()) {
                // 列：表名、rowid、被引用的表、外键序号；不带任何行内容（日志不记用户原文）
                throw SQLiteConstraintException(
                    "deferred foreign key violation: ${cursor.getString(0)} -> ${cursor.getString(2)}"
                )
            }
        }
    }
}
