package com.mygallery.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Preserves v1 rows while converting remote IDs to TEXT and adding Phase 1 metadata. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE `media_items_v2` (
                `id` TEXT NOT NULL,
                `chat_id` INTEGER NOT NULL,
                `message_id` INTEGER NOT NULL,
                `taken_at` INTEGER NOT NULL,
                `width` INTEGER NOT NULL,
                `height` INTEGER NOT NULL,
                `local_path` TEXT,
                `remote_file_id` TEXT NOT NULL,
                `tdlib_file_id` INTEGER NOT NULL,
                `mime_type` TEXT NOT NULL,
                `byte_count` INTEGER NOT NULL,
                `kind` TEXT NOT NULL,
                `download_state` TEXT NOT NULL,
                `caption` TEXT NOT NULL,
                `album_id` INTEGER NOT NULL,
                `edit_date` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            INSERT INTO `media_items_v2` (
                `id`, `chat_id`, `message_id`, `taken_at`, `width`, `height`,
                `local_path`, `remote_file_id`, `tdlib_file_id`, `mime_type`,
                `byte_count`, `kind`, `download_state`, `caption`, `album_id`, `edit_date`
            )
            SELECT
                `id`, `chat_id`, `message_id`, `taken_at`, `width`, `height`,
                `local_path`, CAST(`remote_file_id` AS TEXT), 0, `mime_type`,
                `byte_count`, `kind`, `download_state`, '', 0, 0
            FROM `media_items`
            """.trimIndent(),
        )
        database.execSQL("DROP TABLE `media_items`")
        database.execSQL("ALTER TABLE `media_items_v2` RENAME TO `media_items`")
        database.execSQL("CREATE INDEX `index_media_items_taken_at` ON `media_items` (`taken_at`)")
        database.execSQL(
            "CREATE UNIQUE INDEX `index_media_items_chat_id_message_id` " +
                "ON `media_items` (`chat_id`, `message_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_remote_file_id` ON `media_items` (`remote_file_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_album_id` ON `media_items` (`album_id`)",
        )
        database.execSQL(
            """
            CREATE TABLE `channel_sync_state` (
                `filter` TEXT NOT NULL,
                `next_from_message_id` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `updated_at` INTEGER NOT NULL,
                PRIMARY KEY(`filter`)
            )
            """.trimIndent(),
        )
    }
}

/** Adds independent progressive-image sources without deleting any cached full images. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `minithumbnail` TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `minithumbnail_width` INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `minithumbnail_height` INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnail_path` TEXT")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnail_remote_file_id` TEXT NOT NULL DEFAULT ''")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnail_file_id` INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnail_width` INTEGER NOT NULL DEFAULT 0")
        database.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnail_height` INTEGER NOT NULL DEFAULT 0")
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `thumbnail_download_state` TEXT NOT NULL " +
                "DEFAULT 'NOT_DOWNLOADED'",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_thumbnail_file_id` " +
                "ON `media_items` (`thumbnail_file_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_thumbnail_remote_file_id` " +
                "ON `media_items` (`thumbnail_remote_file_id`)",
        )
    }
}
