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
        Index(value = ["remote_file_id"]),
        Index(value = ["album_id"]),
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
    @ColumnInfo(name = "remote_file_id") val remoteFileId: String,
    @ColumnInfo(name = "tdlib_file_id") val tdlibFileId: Int,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "byte_count") val byteCount: Long,
    val kind: MediaKind,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState,
    val caption: String = "",
    @ColumnInfo(name = "album_id") val albumId: Long = 0,
    @ColumnInfo(name = "edit_date") val editDate: Long = 0,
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
    tdlibFileId = tdlibFileId,
    mimeType = mimeType,
    byteCount = byteCount,
    kind = kind,
    downloadState = downloadState,
    caption = caption,
    albumId = albumId,
    editDate = editDate,
)

/** Preserve an existing local download only when the incoming message still has the same file. */
internal fun MediaItemEntity.withPreservedDownload(previous: MediaItemEntity?): MediaItemEntity {
    if (previous == null || localPath != null) return this
    val sameNativeFile = tdlibFileId != 0 && previous.tdlibFileId == tdlibFileId
    val sameRemoteFile = remoteFileId.isNotEmpty() && previous.remoteFileId == remoteFileId
    // v1 stored a numeric remote_file_id and had no native file.id column. The migration keeps
    // that value as text and leaves native id zero; retain its path for the same message instead
    // of dropping an existing download when the first v2 message arrives.
    val legacyNumericRemoteId = previous.tdlibFileId == 0 &&
        previous.remoteFileId.toLongOrNull() != null
    return if (sameNativeFile || sameRemoteFile || legacyNumericRemoteId) {
        copy(localPath = previous.localPath, downloadState = previous.downloadState)
    } else {
        this
    }
}
