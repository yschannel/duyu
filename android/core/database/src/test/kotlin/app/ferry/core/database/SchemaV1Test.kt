package app.ferry.core.database

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 迁移测试框架：以 `schemas/` 里导出的 JSON 为准（经 test 源集的 assets 读入）。
 * 以后每加一个版本 n：导出 n.json，写 MIGRATION_(n-1)_n，在这里补
 * `helper.runMigrationsAndValidate(n, listOf(MIGRATION_(n-1)_n))`。
 * 用按驱动构造的 helper：Room 2.8.5 的 SupportSQLite 版本在 Robolectric 下会拿库名和完整路径比较而失败。
 */
@RunWith(RobolectricTestRunner::class)
class SchemaV1Test {
    private val context = RuntimeEnvironment.getApplication()
    private val file = context.getDatabasePath("schema-v1-test.db")

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        file,
        AndroidSQLiteDriver(),
        FerryDatabase::class
    )

    @Test
    fun databaseBuiltFromEntitiesMatchesExportedSchema() {
        openWithRoom { }
        // 以导出的 1.json 校验 Room 按实体建出来的表、列、索引、外键
        helper.runMigrationsAndValidate(1, emptyList()).close()
    }

    @Test
    fun databaseBuiltFromExportedSchemaOpensWithRoom() {
        helper.createDatabase(1).apply {
            execSQL("INSERT INTO course_space VALUES ('c', 'n', 'CS', NULL, '[]', 0, 0)")
            close()
        }
        // Room 打开时校验 identity hash：导出的 schema 与实体不一致就会抛异常
        openWithRoom { db ->
            val tables = db.openHelper.readableDatabase.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                    "AND name NOT IN ('room_master_table', 'android_metadata')"
            ).use {
                it.moveToFirst()
                it.getInt(0)
            }
            assertEquals(11, tables)
            assertEquals(1, db.openHelper.readableDatabase.version)
        }
    }

    private fun openWithRoom(block: (FerryDatabase) -> Unit) {
        val db = Room.databaseBuilder(context, FerryDatabase::class.java, file.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase
            block(db)
        } finally {
            db.close()
        }
    }
}
