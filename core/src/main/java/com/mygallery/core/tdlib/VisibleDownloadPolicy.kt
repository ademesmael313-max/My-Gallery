package com.mygallery.core.tdlib

import com.mygallery.core.domain.MediaKind

/** Pure policy for the bounded download window supplied by the lazy grid. */
private fun downloadFileIds(item: VisibleMediaDownload): List<Int> = buildList {
    // A video's original is fetched explicitly by the player/share action. Scrolling must
    // never turn the visible grid into a full-video download queue.
    if (item.kind != MediaKind.VIDEO) add(item.fullFileId)
    add(item.thumbnailFileId)
}.filter { it > 0 }

fun visibleFileIds(items: List<VisibleMediaDownload>): Set<Int> = items
    .flatMap(::downloadFileIds)
    .toSet()

fun offscreenFileIds(previous: Set<Int>, next: List<VisibleMediaDownload>): Set<Int> =
    previous - visibleFileIds(next)

/**
 * Excludes a numeric file ID shared by different media rows. Such a collision is ambiguous after
 * process-local ID reuse; choosing one row could download or update the wrong gallery identity.
 * The same ID may be used for full and thumbnail variants of one row without being ambiguous.
 */
fun withoutAmbiguousFileIds(items: List<VisibleMediaDownload>): List<VisibleMediaDownload> {
    // A malformed snapshot can repeat a media ID with different identities. Never choose one
    // arbitrarily; identical duplicates collapse to one entry and conflicting rows are dropped.
    val distinctItems = items.groupBy { it.mediaId }.mapNotNull { (_, duplicates) ->
        val first = duplicates.first()
        first.takeIf { duplicates.all { duplicate -> duplicate == first } }
    }
    val owners = distinctItems.flatMap { item ->
        downloadFileIds(item).map { fileId -> fileId to item.mediaId }
    }.groupBy({ it.first }, { it.second })
    val ambiguous = owners.filter { (_, mediaIds) -> mediaIds.toSet().size > 1 }.keys
    return distinctItems.filterNot { item ->
        item.fullFileId in ambiguous || item.thumbnailFileId in ambiguous
    }
}

/** TDLib v1.8.72 accepts priorities from 1 through 32; thumbnails win ties. */
fun thumbnailDownloadPriority(index: Int): Int = (32 - index).coerceIn(1, 32)

fun fullDownloadPriority(index: Int): Int = (16 - index).coerceIn(1, 16)
