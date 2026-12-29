package com.mygallery.data.local

import androidx.room.ColumnInfo
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata

/** Cloud/download state is observed separately so timeline grouping does not change on downloads. */
data class CloudMetadataEntity(
    val id: String,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    @ColumnInfo(name = "local_path") val localPath: String?,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState,
    @ColumnInfo(name = "remote_file_id") val remoteFileId: String,
    @ColumnInfo(name = "tdlib_file_id") val tdlibFileId: Int,
    @ColumnInfo(name = "thumbnail_path") val thumbnailPath: String?,
    @ColumnInfo(name = "thumbnail_remote_file_id") val thumbnailRemoteFileId: String,
    @ColumnInfo(name = "thumbnail_file_id") val thumbnailFileId: Int,
    @ColumnInfo(name = "thumbnail_download_state") val thumbnailDownloadState: DownloadState,
    val kind: MediaKind,
)

fun CloudMetadataEntity.toCloudTimelineMetadata(): TimelineMetadata = TimelineMetadata(
    id = id,
    messageId = messageId,
    takenAt = takenAt,
    localPath = localPath,
    downloadState = downloadState,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailDownloadState = thumbnailDownloadState,
    kind = kind,
)
