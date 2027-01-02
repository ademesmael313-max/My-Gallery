package com.mygallery.core.tdlib

/** Converts TDLib byte counters to a bounded player progress value. */
fun normalizedDownloadProgress(
    downloadedBytes: Long,
    totalBytes: Long,
    completed: Boolean = false,
): Float {
    if (completed) return 1f
    if (totalBytes <= 0L) return 0f
    return (downloadedBytes.coerceAtLeast(0L).toDouble() / totalBytes)
        .coerceIn(0.0, 1.0).toFloat()
}
