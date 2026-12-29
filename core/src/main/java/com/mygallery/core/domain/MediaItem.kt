package com.mygallery.core.domain

enum class MediaKind {
    PHOTO,
    VIDEO,
}

enum class DownloadState {
    NOT_DOWNLOADED,
    DOWNLOADING,
    DOWNLOADED,
    FAILED,
}

data class MediaItem(
    val id: String,
    val chatId: Long,
    val messageId: Long,
    val takenAt: Long,
    val width: Int,
    val height: Int,
    val localPath: String?,
    /** TDLib remote.unique_id; it is a string and can differ from the native file.id. */
    val remoteFileId: String,
    /** TDLib's process-local file.id, used to correlate updateFile and downloads. */
    val tdlibFileId: Int,
    val mimeType: String,
    val byteCount: Long,
    val kind: MediaKind,
    val downloadState: DownloadState,
    val caption: String = "",
    val albumId: Long = 0,
    /** Unix time in milliseconds; zero when the message has not been edited. */
    val editDate: Long = 0,
    /** Base64-encoded TDLib minithumbnail bytes, shown while network images load. */
    val minithumbnail: String = "",
    val minithumbnailWidth: Int = 0,
    val minithumbnailHeight: Int = 0,
    val thumbnailPath: String? = null,
    val thumbnailRemoteFileId: String = "",
    val thumbnailFileId: Int = 0,
    val thumbnailWidth: Int = 0,
    val thumbnailHeight: Int = 0,
    val thumbnailDownloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    /** True only for a lightweight timeline placeholder, never for a Room entity. */
    val isPlaceholder: Boolean = false,
)

data class TimelineMetadata(
    val id: String,
    val messageId: Long,
    val takenAt: Long,
)
