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
    val remoteFileId: Int,
    val mimeType: String,
    val byteCount: Long,
    val kind: MediaKind,
    val downloadState: DownloadState,
)
