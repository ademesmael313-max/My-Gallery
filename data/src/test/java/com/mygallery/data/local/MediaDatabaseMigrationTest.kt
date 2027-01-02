package com.mygallery.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class MediaDatabaseMigrationTest {
    @Test
    fun `v11 adds separate download identities without copying unique ids`() {
        val statements = recordStatements { MIGRATION_10_11.migrate(it) }

        assertEquals(10, MIGRATION_10_11.startVersion)
        assertEquals(11, MIGRATION_10_11.endVersion)
        assertEquals(5, statements.size)
        val sql = statements.joinToString("\n")
        assertTrue(sql.contains("ALTER TABLE `media_items` ADD COLUMN `remote_id` TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("ALTER TABLE `media_items` ADD COLUMN `thumbnail_remote_id` TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("ALTER TABLE `backup_items` ADD COLUMN `remote_id` TEXT NOT NULL DEFAULT ''"))
        assertTrue(sql.contains("index_media_items_remote_id"))
        assertTrue(sql.contains("index_media_items_thumbnail_remote_id"))
        // In particular, do not copy remote_file_id (unique_id) into remote_id (remote.id).
        assertTrue(statements.none { it.contains("INSERT INTO") })
        assertTrue(statements.none { it.contains("remote_file_id =") })
        // The recovery table deliberately keeps its raw v1 numeric column through v11.
        assertTrue(statements.none { it.contains("legacy_media_item_duplicates") })
    }

    @Test
    fun `v1 recovery keeps raw numeric duplicate values separate from canonical text ids`() {
        val statements = recordStatements { MIGRATION_1_2.migrate(it) }

        val recoveryTable = statements.single { it.contains("CREATE TABLE `legacy_media_item_duplicates`") }
        val canonicalInsert = statements.single { it.contains("INSERT INTO `media_items_v2`") }
        val recoveryInsert = statements.single { it.contains("INSERT INTO `legacy_media_item_duplicates`") }
        assertTrue(recoveryTable.contains("`remote_file_id` INTEGER NOT NULL"))
        assertTrue(canonicalInsert.contains("CAST(`remote_file_id` AS TEXT)"))
        assertTrue(recoveryInsert.contains("candidate.`remote_file_id`"))
        assertTrue(recoveryInsert.contains("`duplicate_of_id`"))
    }

    @Test
    fun `v12 additively adds video duration and streaming metadata`() {
        val statements = recordStatements { MIGRATION_11_12.migrate(it) }

        assertEquals(11, MIGRATION_11_12.startVersion)
        assertEquals(12, MIGRATION_11_12.endVersion)
        assertEquals(2, statements.size)
        val sql = statements.joinToString("\n")
        assertTrue(sql.contains("ALTER TABLE `media_items` ADD COLUMN `duration` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(sql.contains("ALTER TABLE `media_items` ADD COLUMN `supports_streaming` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(statements.none { it.contains("DROP TABLE") })
        assertTrue(statements.none { it.contains("INSERT INTO") })
        assertTrue(statements.none { it.contains("DELETE FROM") })
    }

    private fun recordStatements(migrate: (SupportSQLiteDatabase) -> Unit): List<String> {
        val statements = mutableListOf<String>()
        val database = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            require(method.name == "execSQL") { "Unexpected database call: ${method.name}" }
            statements += args[0] as String
            null
        } as SupportSQLiteDatabase
        migrate(database)
        return statements
    }
}
