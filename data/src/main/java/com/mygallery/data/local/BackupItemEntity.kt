package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mygallery.core.backup.BackupItem
import com.mygallery.core.backup.BackupState

@Entity(
    tableName = "backup_items",
    indices = [
        Index(value = ["content_hash"]),
        Index(value = ["idempotency_token"]),
        Index(value = ["source_uri"], unique = true),
    ],
)
data class BackupItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "source_uri") val sourceUri: String,
    @ColumnInfo(name = "source_path") val sourcePath: String?,
    @ColumnInfo(name = "staged_path") val stagedPath: String?,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "content_hash") val contentHash: String = "",
    val state: String = BackupState.PENDING.name,
    val progress: Int = 0,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "remote_message_id") val remoteMessageId: Long = 0L,
    @ColumnInfo(name = "remote_file_id") val remoteUniqueId: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "verified_at") val verifiedAt: Long = 0L,
    @ColumnInfo(name = "source_deleted_at") val sourceDeletedAt: Long = 0L,
    /** A stable marker for reconciling a send whose response was lost. */
    @ColumnInfo(name = "idempotency_token", defaultValue = "") val idempotencyToken: String = "",
    /** True once TDLib may have accepted the send, including after a process crash. */
    @ColumnInfo(name = "send_attempted", defaultValue = "0") val sendAttempted: Boolean = false,
    @ColumnInfo(name = "remote_id", defaultValue = "''") val remoteFileId: String = "",
)

fun BackupItemEntity.toBackupItem(): BackupItem = BackupItem(
    id = id,
    sourceUri = sourceUri,
    sourcePath = sourcePath,
    stagedPath = stagedPath,
    fileName = fileName,
    contentHash = contentHash,
    state = BackupState.valueOf(state),
    progress = progress,
    errorMessage = errorMessage,
    remoteMessageId = remoteMessageId,
    remoteUniqueId = remoteUniqueId,
    remoteFileId = remoteFileId,
    idempotencyToken = idempotencyToken,
    createdAt = createdAt,
    updatedAt = updatedAt,
    verifiedAt = verifiedAt,
    sourceDeletedAt = sourceDeletedAt,
)
