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
    val remoteUniqueId: String,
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
    val thumbnailRemoteUniqueId: String = "",
    val thumbnailFileId: Int = 0,
    val thumbnailWidth: Int = 0,
    val thumbnailHeight: Int = 0,
    val thumbnailDownloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    /** True only for a lightweight timeline placeholder, never for a Room entity. */
    val isPlaceholder: Boolean = false,
    /** Original document name when Telegram supplied one; compressed photos may not have it. */
    val fileName: String = "",
    /** True for Telegram's compressed messagePhoto representation, not an original document. */
    val isCompressedPhoto: Boolean = false,
    val isFavorite: Boolean = false,
    val isLocked: Boolean = false,
    /** Zero means not trashed; otherwise this is the local trash timestamp in milliseconds. */
    val trashedAt: Long = 0L,
    /** True for an editor-created local copy rather than a channel message. */
    val isLocalCopy: Boolean = false,
    val smartLabels: List<String> = emptyList(),
    val smartText: String = "",
    val smartIndexedAt: Long = 0L,
    val smartStatus: String = "PENDING",
    val smartAttempts: Int = 0,
    val smartNextAttemptAt: Long = 0L,
    val smartError: String = "",
    /** Zero is visible; a future value hides the item until that epoch millisecond. */
    val capsuleUntil: Long = 0L,
    /** TDLib remote.id; this opaque string is the identifier accepted by getRemoteFile. */
    val remoteFileId: String = "",
    /** TDLib remote.id for the thumbnail variant. */
    val thumbnailRemoteFileId: String = "",
    /** TDLib video duration in seconds; zero means unknown. */
    val duration: Long = 0L,
    /** Whether TDLib expects this video to be streamed rather than downloaded whole. */
    val supportsStreaming: Boolean = false,
)

data class TimelineMetadata(
    val id: String,
    val messageId: Long,
    val takenAt: Long,
    val localPath: String? = null,
    val downloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    val remoteUniqueId: String = "",
    val tdlibFileId: Int = 0,
    val thumbnailPath: String? = null,
    val thumbnailRemoteUniqueId: String = "",
    val thumbnailFileId: Int = 0,
    val thumbnailDownloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    val minithumbnail: String = "",
    val kind: MediaKind = MediaKind.PHOTO,
    val remoteFileId: String = "",
    val thumbnailRemoteFileId: String = "",
    /** Video duration in seconds, retained in lightweight timeline placeholders. */
    val duration: Long = 0L,
)
