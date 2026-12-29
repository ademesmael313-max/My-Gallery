package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind

@Entity(
    tableName = "media_items",
    indices = [
        Index(value = ["taken_at"]),
        Index(value = ["chat_id", "message_id"], unique = true),
    ],
)
data class MediaItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "local_path") val localPath: String?,
    @ColumnInfo(name = "remote_file_id") val remoteFileId: Int,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "byte_count") val byteCount: Long,
    val kind: MediaKind,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState,
)

fun MediaItemEntity.toMediaItem(): MediaItem = MediaItem(
    id = id,
    chatId = chatId,
    messageId = messageId,
    takenAt = takenAt,
    width = width,
    height = height,
    localPath = localPath,
    remoteFileId = remoteFileId,
    mimeType = mimeType,
    byteCount = byteCount,
    kind = kind,
    downloadState = downloadState,
)
