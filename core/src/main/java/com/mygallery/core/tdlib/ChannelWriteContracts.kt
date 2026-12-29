package com.mygallery.core.tdlib

/** A remote document whose uploaded size and identity have been verified by TDLib. */
data class UploadedDocument(
    val messageId: Long,
    val fileId: Int,
    val remoteFileId: String,
    val byteCount: Long,
)
