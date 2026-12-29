package com.mygallery.core.tdlib

/** Pure policy for the bounded download window supplied by the lazy grid. */
fun visibleFileIds(items: List<VisibleMediaDownload>): Set<Int> = items
    .flatMap { item -> listOf(item.fullFileId, item.thumbnailFileId) }
    .filter { it > 0 }
    .toSet()

fun offscreenFileIds(previous: Set<Int>, next: List<VisibleMediaDownload>): Set<Int> =
    previous - visibleFileIds(next)

/** TDLib v1.8.72 accepts priorities from 1 through 32; thumbnails win ties. */
fun thumbnailDownloadPriority(index: Int): Int = (32 - index).coerceIn(1, 32)

fun fullDownloadPriority(index: Int): Int = (16 - index).coerceIn(1, 16)
