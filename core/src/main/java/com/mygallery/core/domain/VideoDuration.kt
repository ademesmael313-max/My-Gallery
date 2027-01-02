package com.mygallery.core.domain

/** Formats TDLib's seconds-based duration for timeline and player labels. */
fun formatVideoDuration(durationSeconds: Long): String {
    val totalSeconds = durationSeconds.coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = totalSeconds % 3_600L / 60L
    val seconds = totalSeconds % 60L
    fun twoDigits(value: Long): String = value.toString().padStart(2, '0')
    return if (hours > 0L) {
        "$hours:${twoDigits(minutes)}:${twoDigits(seconds)}"
    } else {
        "${twoDigits(minutes)}:${twoDigits(seconds)}"
    }
}
