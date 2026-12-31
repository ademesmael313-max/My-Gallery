package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A v1 row which could not occupy the unique (chat_id, message_id) gallery index.
 *
 * The canonical row remains in [MediaItemEntity]. This table is recovery data, not a second
 * gallery view: it preserves the original values and points at the canonical row without
 * inventing a new Telegram message identity or deleting the cached duplicate.
 */
@Entity(tableName = "legacy_media_item_duplicates")
data class LegacyMediaItemDuplicateEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "local_path") val localPath: String?,
    /**
     * Raw v1 numeric value, stored as INTEGER in the recovery table. It is neither a TDLib
     * unique_id nor a remote.id and is never copied into a v11 download/backfill column.
     */
    @ColumnInfo(name = "remote_file_id") val legacyRemoteFileId: Long,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "byte_count") val byteCount: Long,
    val kind: String,
    @ColumnInfo(name = "download_state") val downloadState: String,
    @ColumnInfo(name = "duplicate_of_id") val duplicateOfId: String,
)
