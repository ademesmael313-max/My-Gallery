package com.mygallery.core.domain

import java.io.File

/** A video is playable only when its complete local original is available. */
fun isCompleteVideoFile(item: MediaItem, path: String?): Boolean {
    if (item.kind != MediaKind.VIDEO || path.isNullOrEmpty()) return false
    val file = File(path)
    return file.isFile && file.length() > 0L &&
        (item.byteCount <= 0L || file.length() == item.byteCount)
}

/** Access checks shared by explicit video download, share, and save actions. */
fun isVideoActionAllowed(item: MediaItem): Boolean =
    item.kind == MediaKind.VIDEO && !item.isPlaceholder && !item.isLocked &&
        item.trashedAt == 0L && !isTimeCapsuleHidden(item.capsuleUntil)
