package com.mygallery.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Preserves v1 rows while converting remote IDs to TEXT and adding Phase 1 metadata. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // v1 did not enforce the later unique chat/message index. Keep non-canonical rows in a
        // recovery table instead of failing the whole upgrade or silently discarding their files.
        database.execSQL(
            """
            CREATE TABLE `legacy_media_item_duplicates` (
                `id` TEXT NOT NULL,
                `chat_id` INTEGER NOT NULL,
                `message_id` INTEGER NOT NULL,
                `taken_at` INTEGER NOT NULL,
                `width` INTEGER NOT NULL,
                `height` INTEGER NOT NULL,
                `local_path` TEXT,
                `remote_file_id` INTEGER NOT NULL,
                `mime_type` TEXT NOT NULL,
                `byte_count` INTEGER NOT NULL,
                `kind` TEXT NOT NULL,
                `download_state` TEXT NOT NULL,
                `duplicate_of_id` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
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
            FROM `media_items` AS candidate
            WHERE NOT EXISTS (
                SELECT 1 FROM `media_items` AS earlier
                WHERE earlier.`chat_id` = candidate.`chat_id`
                  AND earlier.`message_id` = candidate.`message_id`
                  AND earlier.`id` < candidate.`id`
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            INSERT INTO `legacy_media_item_duplicates` (
                `id`, `chat_id`, `message_id`, `taken_at`, `width`, `height`,
                `local_path`, `remote_file_id`, `mime_type`, `byte_count`, `kind`,
                `download_state`, `duplicate_of_id`
            )
            SELECT
                candidate.`id`, candidate.`chat_id`, candidate.`message_id`, candidate.`taken_at`,
                candidate.`width`, candidate.`height`, candidate.`local_path`, candidate.`remote_file_id`,
                candidate.`mime_type`, candidate.`byte_count`, candidate.`kind`, candidate.`download_state`,
                (SELECT canonical.`id` FROM `media_items` AS canonical
                 WHERE canonical.`chat_id` = candidate.`chat_id`
                   AND canonical.`message_id` = candidate.`message_id`
                 ORDER BY canonical.`id` LIMIT 1)
            FROM `media_items` AS candidate
            WHERE EXISTS (
                SELECT 1 FROM `media_items` AS earlier
                WHERE earlier.`chat_id` = candidate.`chat_id`
                  AND earlier.`message_id` = candidate.`message_id`
                  AND earlier.`id` < candidate.`id`
            )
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

/** Phase 5 library metadata and verified device-backup records. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // Rebuild rather than only ADD COLUMN: v3 databases created by Room and databases
        // upgraded through 2→3 can differ in SQL defaults. The canonical v4 table gives both
        // histories the same schema while preserving every existing media row.
        database.execSQL(
            """
            CREATE TABLE `media_items_v4` (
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
                `minithumbnail` TEXT NOT NULL DEFAULT '',
                `minithumbnail_width` INTEGER NOT NULL DEFAULT 0,
                `minithumbnail_height` INTEGER NOT NULL DEFAULT 0,
                `thumbnail_path` TEXT,
                `thumbnail_remote_file_id` TEXT NOT NULL DEFAULT '',
                `thumbnail_file_id` INTEGER NOT NULL DEFAULT 0,
                `thumbnail_width` INTEGER NOT NULL DEFAULT 0,
                `thumbnail_height` INTEGER NOT NULL DEFAULT 0,
                `thumbnail_download_state` TEXT NOT NULL DEFAULT 'NOT_DOWNLOADED',
                `file_name` TEXT NOT NULL DEFAULT '',
                `is_compressed_photo` INTEGER NOT NULL DEFAULT 0,
                `is_favorite` INTEGER NOT NULL DEFAULT 0,
                `is_locked` INTEGER NOT NULL DEFAULT 0,
                `trashed_at` INTEGER NOT NULL DEFAULT 0,
                `is_local_copy` INTEGER NOT NULL DEFAULT 0,
                `smart_labels` TEXT NOT NULL DEFAULT '',
                `smart_text` TEXT NOT NULL DEFAULT '',
                `smart_indexed_at` INTEGER NOT NULL DEFAULT 0,
                `smart_status` TEXT NOT NULL DEFAULT 'PENDING',
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            INSERT INTO `media_items_v4` (
                `id`, `chat_id`, `message_id`, `taken_at`, `width`, `height`,
                `local_path`, `remote_file_id`, `tdlib_file_id`, `mime_type`,
                `byte_count`, `kind`, `download_state`, `caption`, `album_id`, `edit_date`,
                `minithumbnail`, `minithumbnail_width`, `minithumbnail_height`,
                `thumbnail_path`, `thumbnail_remote_file_id`, `thumbnail_file_id`,
                `thumbnail_width`, `thumbnail_height`, `thumbnail_download_state`
            )
            SELECT
                `id`, `chat_id`, `message_id`, `taken_at`, `width`, `height`,
                `local_path`, `remote_file_id`, `tdlib_file_id`, `mime_type`,
                `byte_count`, `kind`, `download_state`, `caption`, `album_id`, `edit_date`,
                `minithumbnail`, `minithumbnail_width`, `minithumbnail_height`,
                `thumbnail_path`, `thumbnail_remote_file_id`, `thumbnail_file_id`,
                `thumbnail_width`, `thumbnail_height`, `thumbnail_download_state`
            FROM `media_items`
            """.trimIndent(),
        )
        database.execSQL("DROP TABLE `media_items`")
        database.execSQL("ALTER TABLE `media_items_v4` RENAME TO `media_items`")
        database.execSQL("CREATE INDEX `index_media_items_taken_at` ON `media_items` (`taken_at`)")
        database.execSQL(
            "CREATE UNIQUE INDEX `index_media_items_chat_id_message_id` " +
                "ON `media_items` (`chat_id`, `message_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_remote_file_id` ON `media_items` (`remote_file_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_thumbnail_file_id` " +
                "ON `media_items` (`thumbnail_file_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_thumbnail_remote_file_id` " +
                "ON `media_items` (`thumbnail_remote_file_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_album_id` ON `media_items` (`album_id`)",
        )
        database.execSQL(
            """
            CREATE TABLE `backup_items` (
                `id` TEXT NOT NULL,
                `source_uri` TEXT NOT NULL,
                `source_path` TEXT,
                `staged_path` TEXT,
                `file_name` TEXT NOT NULL,
                `content_hash` TEXT NOT NULL,
                `state` TEXT NOT NULL,
                `progress` INTEGER NOT NULL,
                `error_message` TEXT,
                `remote_message_id` INTEGER NOT NULL,
                `remote_file_id` TEXT NOT NULL,
                `created_at` INTEGER NOT NULL,
                `updated_at` INTEGER NOT NULL,
                `verified_at` INTEGER NOT NULL,
                `source_deleted_at` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            "CREATE INDEX `index_backup_items_content_hash` ON `backup_items` (`content_hash`)",
        )
        database.execSQL(
            "CREATE UNIQUE INDEX `index_backup_items_source_uri` ON `backup_items` (`source_uri`)",
        )
    }
}

/** Adds durable send-attempt identity and conservative post-restart reconciliation state. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `backup_items` ADD COLUMN `idempotency_token` TEXT NOT NULL DEFAULT ''",
        )
        database.execSQL(
            "ALTER TABLE `backup_items` ADD COLUMN `send_attempted` INTEGER NOT NULL DEFAULT 0",
        )
        // A v4 row can have lost its message ID in the old crash window, including after the
        // old retry action reset a row to PENDING. Conservatively reconcile every old nonterminal
        // row; only verified/duplicate terminal rows are known not to need a new send.
        database.execSQL(
            "UPDATE `backup_items` SET `send_attempted` = 1 " +
                "WHERE `state` NOT IN ('VERIFIED', 'DUPLICATE') OR `remote_message_id` != 0",
        )
        database.execSQL(
            "CREATE INDEX `index_backup_items_idempotency_token` " +
                "ON `backup_items` (`idempotency_token`)",
        )
    }
}

/** Adds resumable ML indexing state and durable recent-search history. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `smart_attempts` INTEGER NOT NULL DEFAULT 0",
        )
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `smart_next_attempt_at` INTEGER NOT NULL DEFAULT 0",
        )
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `smart_error` TEXT NOT NULL DEFAULT ''",
        )
        database.execSQL(
            """
            CREATE TABLE `search_history` (
                `id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                `query` TEXT NOT NULL DEFAULT '',
                `date` TEXT NOT NULL DEFAULT '',
                `month` TEXT NOT NULL DEFAULT '',
                `category` TEXT NOT NULL DEFAULT 'all',
                `created_at` INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        database.execSQL(
            "CREATE INDEX `index_search_history_created_at` " +
                "ON `search_history` (`created_at`)",
        )
    }
}

/** Adds durable full-history reconciliation state without rebuilding any existing table. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE `channel_reconciliation_pass` (
                `chat_id` INTEGER NOT NULL,
                `pass_id` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `error` TEXT NOT NULL DEFAULT '',
                `updated_at` INTEGER NOT NULL,
                PRIMARY KEY(`chat_id`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            CREATE TABLE `channel_reconciliation_cursor` (
                `chat_id` INTEGER NOT NULL,
                `filter` TEXT NOT NULL,
                `pass_id` TEXT NOT NULL,
                `next_from_message_id` INTEGER NOT NULL DEFAULT 0,
                `complete` INTEGER NOT NULL DEFAULT 0,
                `requested_cursors` TEXT NOT NULL DEFAULT '',
                `updated_at` INTEGER NOT NULL,
                PRIMARY KEY(`chat_id`, `filter`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            CREATE TABLE `channel_reconciled_messages` (
                `pass_id` TEXT NOT NULL,
                `chat_id` INTEGER NOT NULL,
                `message_id` INTEGER NOT NULL,
                `is_media` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`pass_id`, `chat_id`, `message_id`)
            )
            """.trimIndent(),
        )
        database.execSQL(
            "CREATE INDEX `index_channel_reconciled_messages_chat_media` " +
                "ON `channel_reconciled_messages` (`chat_id`, `is_media`)",
        )
    }
}

/** Adds opt-in, encrypted on-device face groups without changing the Phase 7 smart index. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `capsule_until` INTEGER NOT NULL DEFAULT 0",
        )
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE `people` (
                `id` TEXT NOT NULL,
                `name_ciphertext` BLOB NOT NULL,
                `name_iv` BLOB NOT NULL,
                `hidden` INTEGER NOT NULL DEFAULT 0,
                `created_at` INTEGER NOT NULL DEFAULT 0,
                `updated_at` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        database.execSQL("CREATE INDEX `index_people_hidden` ON `people` (`hidden`)")
        database.execSQL(
            """
            CREATE TABLE `faces` (
                `media_id` TEXT NOT NULL,
                `face_key` TEXT NOT NULL,
                `person_id` TEXT NOT NULL,
                `embedding_ciphertext` BLOB NOT NULL,
                `embedding_iv` BLOB NOT NULL,
                `thumbnail_ciphertext` BLOB NOT NULL,
                `thumbnail_iv` BLOB NOT NULL,
                `model_version` TEXT NOT NULL DEFAULT '',
                `indexed_at` INTEGER NOT NULL DEFAULT 0,
                `manual` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`media_id`, `face_key`),
                FOREIGN KEY(`media_id`) REFERENCES `media_items`(`id`) ON DELETE CASCADE,
                FOREIGN KEY(`person_id`) REFERENCES `people`(`id`) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        database.execSQL("CREATE INDEX `index_faces_person_id` ON `faces` (`person_id`)")
        database.execSQL("CREATE INDEX `index_faces_media_id` ON `faces` (`media_id`)")
        database.execSQL(
            """
            CREATE TABLE `face_corrections` (
                `media_id` TEXT NOT NULL,
                `face_key` TEXT NOT NULL,
                `person_id` TEXT NOT NULL,
                `updated_at` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`media_id`, `face_key`),
                FOREIGN KEY(`media_id`) REFERENCES `media_items`(`id`) ON DELETE CASCADE,
                FOREIGN KEY(`person_id`) REFERENCES `people`(`id`) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        database.execSQL(
            "CREATE INDEX `index_face_corrections_media_id` " +
                "ON `face_corrections` (`media_id`)",
        )
        database.execSQL(
            """
            CREATE TABLE `face_index_state` (
                `media_id` TEXT NOT NULL,
                `status` TEXT NOT NULL DEFAULT 'PENDING',
                `attempts` INTEGER NOT NULL DEFAULT 0,
                `next_attempt_at` INTEGER NOT NULL DEFAULT 0,
                `error` TEXT NOT NULL DEFAULT '',
                `indexed_at` INTEGER NOT NULL DEFAULT 0,
                `source_signature` TEXT NOT NULL DEFAULT '',
                `model_version` TEXT NOT NULL DEFAULT '',
                PRIMARY KEY(`media_id`),
                FOREIGN KEY(`media_id`) REFERENCES `media_items`(`id`) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
    }
}

/** Adds the legacy duplicate recovery table to databases which started at v2 or later. */
/** Separates TDLib remote.id download identifiers from the existing unique_id matching keys. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(database: SupportSQLiteDatabase) {
        // v10 remote_file_id values are unique_id values. Do not copy them into remote_id:
        // getRemoteFile requires RemoteFile.id, and sync will fill the new columns explicitly.
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `remote_id` TEXT NOT NULL DEFAULT ''",
        )
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `thumbnail_remote_id` TEXT NOT NULL DEFAULT ''",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_remote_id` ON `media_items` (`remote_id`)",
        )
        database.execSQL(
            "CREATE INDEX `index_media_items_thumbnail_remote_id` " +
                "ON `media_items` (`thumbnail_remote_id`)",
        )
        database.execSQL(
            "ALTER TABLE `backup_items` ADD COLUMN `remote_id` TEXT NOT NULL DEFAULT ''",
        )
    }
}

/** Adds video metadata without rebuilding rows or changing existing photo/local state. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `duration` INTEGER NOT NULL DEFAULT 0",
        )
        database.execSQL(
            "ALTER TABLE `media_items` ADD COLUMN `supports_streaming` INTEGER NOT NULL DEFAULT 0",
        )
        // Duration/streaming are filled by the next complete channel reconciliation. In
        // particular, older video documents do not need a destructive backfill here.
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `legacy_media_item_duplicates` (
                `id` TEXT NOT NULL,
                `chat_id` INTEGER NOT NULL,
                `message_id` INTEGER NOT NULL,
                `taken_at` INTEGER NOT NULL,
                `width` INTEGER NOT NULL,
                `height` INTEGER NOT NULL,
                `local_path` TEXT,
                `remote_file_id` INTEGER NOT NULL,
                `mime_type` TEXT NOT NULL,
                `byte_count` INTEGER NOT NULL,
                `kind` TEXT NOT NULL,
                `download_state` TEXT NOT NULL,
                `duplicate_of_id` TEXT NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
    }
}
