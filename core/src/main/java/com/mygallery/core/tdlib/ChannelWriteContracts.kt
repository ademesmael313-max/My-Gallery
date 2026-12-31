package com.mygallery.core.tdlib

/** A remote document whose uploaded size and identity have been verified by TDLib. */
data class UploadedDocument(
    val messageId: Long,
    val fileId: Int,
    val remoteUniqueId: String,
    val byteCount: Long,
    /** TDLib remote.id used by getRemoteFile; remoteUniqueId remains the matching key. */
    val remoteFileId: String = "",
)
