package com.mygallery.data.local

import androidx.room.ColumnInfo
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata

/** Discovery-only projection; miniature bytes are deliberately excluded from TimelineMetadataEntity. */
data class DiscoveryMetadataEntity(
    val id: String,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    @ColumnInfo(name = "local_path") val localPath: String?,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState,
    @ColumnInfo(name = "remote_file_id") val remoteUniqueId: String,
    @ColumnInfo(name = "tdlib_file_id") val tdlibFileId: Int,
    @ColumnInfo(name = "thumbnail_path") val thumbnailPath: String?,
    @ColumnInfo(name = "thumbnail_remote_file_id") val thumbnailRemoteUniqueId: String,
    @ColumnInfo(name = "thumbnail_file_id") val thumbnailFileId: Int,
    @ColumnInfo(name = "thumbnail_download_state") val thumbnailDownloadState: DownloadState,
    @ColumnInfo(name = "minithumbnail") val minithumbnail: String,
    val kind: MediaKind,
    @ColumnInfo(name = "remote_id") val remoteFileId: String = "",
    @ColumnInfo(name = "thumbnail_remote_id") val thumbnailRemoteFileId: String = "",
    val duration: Long = 0L,
)

fun DiscoveryMetadataEntity.toDiscoveryTimelineMetadata(): TimelineMetadata = TimelineMetadata(
    id = id,
    messageId = messageId,
    takenAt = takenAt,
    localPath = localPath,
    downloadState = downloadState,
    remoteUniqueId = remoteUniqueId,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteUniqueId = thumbnailRemoteUniqueId,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailDownloadState = thumbnailDownloadState,
    minithumbnail = minithumbnail,
    kind = kind,
    duration = duration,
)
