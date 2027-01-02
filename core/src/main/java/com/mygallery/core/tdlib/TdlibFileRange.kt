package com.mygallery.core.tdlib

/** A ready byte range in TDLib's sparse local file. Offsets are absolute file offsets. */
data class TdlibFileRange(
    val path: String,
    val offset: Long,
    val readyBytes: Long,
    /** Exact file size when known; zero means unknown. */
    val fileSize: Long,
    val completed: Boolean,
)

/**
 * Validates that TDLib's ready prefix covers the complete requested interval.
 * [localFileLength] is the sparse file's length, not its logical media duration or byte count.
 */
fun resolveTdlibFileRange(
    path: String,
    requestedOffset: Long,
    requestedLimit: Long,
    downloadOffset: Long,
    downloadedPrefixSize: Long,
    reportedSize: Long,
    localFileLength: Long,
    completed: Boolean,
): TdlibFileRange? {
    require(requestedOffset >= 0L && requestedLimit > 0L) {
        "A non-negative offset and positive limit are required."
    }
    if (path.isBlank() || downloadOffset < 0L || downloadedPrefixSize < 0L ||
        reportedSize < 0L || localFileLength < 0L
    ) return null

    val fileSize = if (reportedSize > 0L) {
        reportedSize
    } else if (completed && localFileLength > 0L) {
        localFileLength
    } else {
        0L
    }
    if (fileSize > 0L && requestedOffset == fileSize) {
        return TdlibFileRange(
            path = path,
            offset = requestedOffset,
            readyBytes = 0L,
            fileSize = fileSize,
            completed = completed,
        )
    }
    if (fileSize > 0L && requestedOffset > fileSize) return null
    val requestedEnd = saturatingAdd(requestedOffset, requestedLimit)
    val requestedEndClamped = if (fileSize > 0L) minOf(requestedEnd, fileSize) else requestedEnd
    val requestedLength = (requestedEndClamped - requestedOffset).coerceAtLeast(0L)
    val availableEnd = saturatingAdd(downloadOffset, downloadedPrefixSize)
    val coversRequest = requestedLength > 0L && downloadedPrefixSize > 0L &&
        downloadOffset <= requestedOffset && availableEnd >= requestedEndClamped &&
        localFileLength >= availableEnd
    if (!coversRequest) return null
    return TdlibFileRange(
        path = path,
        offset = requestedOffset,
        readyBytes = requestedLength,
        fileSize = fileSize,
        completed = completed,
    )
}

private fun saturatingAdd(left: Long, right: Long): Long =
    if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right
