package com.mygallery.core.domain

import java.util.Calendar
import java.util.TimeZone

/** A user-visible album. Automatic albums contain only currently visible, unlocked photos. */
data class GalleryAlbum(
    val id: String,
    val title: String,
    val itemIds: List<String>,
    val automatic: Boolean = false,
)

private val captionHashtag = Regex("(?<![\\p{L}\\p{N}_#])#([\\p{L}\\p{N}_]+)")

/** Extracts caption hashtags without treating an email address or an embedded hash as a tag. */
fun captionHashtags(caption: String): List<String> =
    captionHashtag.findAll(caption)
        .map { it.groupValues[1].lowercase() }
        .distinct()
        .sorted()
        .toList()

/**
 * Builds albums from Telegram media albums and caption hashtags. Explicit media albums retain
 * their stable Telegram ID; hashtag albums use a local, deterministic ID.
 */
fun buildAlbums(
    items: List<MediaItem>,
    now: Long = System.currentTimeMillis(),
    includeCapsules: Boolean = false,
): List<GalleryAlbum> {
    val visible = items.filter { item ->
        !item.isLocked && item.trashedAt == 0L && item.kind == MediaKind.PHOTO &&
            (includeCapsules || !isTimeCapsuleHidden(item.capsuleUntil, now))
    }
    val mediaAlbums = visible.filter { it.albumId != 0L }
        .groupBy { it.albumId }
        .toSortedMap()
        .map { (albumId, albumItems) ->
            GalleryAlbum(
                id = "telegram:$albumId",
                title = "Album $albumId",
                itemIds = albumItems.sortedByDescending { it.takenAt }.map { it.id },
            )
        }
    val hashtagAlbums = visible.flatMap { item ->
        captionHashtags(item.caption).map { tag -> tag to item.id }
    }.groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (tag, ids) ->
            GalleryAlbum(
                id = "hashtag:$tag",
                title = "#$tag",
                itemIds = visible.filter { it.id in ids.toSet() }
                    .sortedByDescending { it.takenAt }
                    .map { it.id },
                automatic = true,
            )
        }
    return mediaAlbums + hashtagAlbums
}

/** Same month and day in an earlier year, with locked and trashed items always excluded. */
fun onThisDayItems(items: List<MediaItem>, now: Long = System.currentTimeMillis()): List<MediaItem> {
    val current = calendarAt(now)
    return items.filter { item ->
        if (item.isLocked || item.trashedAt != 0L || item.kind != MediaKind.PHOTO ||
            item.takenAt <= 0L || isTimeCapsuleHidden(item.capsuleUntil, now)
        ) {
            return@filter false
        }
        val taken = calendarAt(item.takenAt)
        taken.get(Calendar.MONTH) == current.get(Calendar.MONTH) &&
            taken.get(Calendar.DAY_OF_MONTH) == current.get(Calendar.DAY_OF_MONTH) &&
            taken.get(Calendar.YEAR) < current.get(Calendar.YEAR)
    }.sortedByDescending { it.takenAt }
}

/** Photos from the requested month; locked and trashed items never enter a memory reel. */
fun monthlyMemoryItems(
    items: List<MediaItem>,
    year: Int,
    monthZeroBased: Int,
    now: Long = System.currentTimeMillis(),
): List<MediaItem> {
    require(monthZeroBased in 0..11)
    val start = calendarAt(0L).apply {
        clear()
        set(year, monthZeroBased, 1, 0, 0, 0)
    }.timeInMillis
    val endCalendar = calendarAt(start).apply {
        add(Calendar.MONTH, 1)
    }
    return items.filter { item ->
        !item.isLocked && item.trashedAt == 0L && item.kind == MediaKind.PHOTO &&
            !isTimeCapsuleHidden(item.capsuleUntil, now) &&
            item.takenAt >= start && item.takenAt < endCalendar.timeInMillis
    }.sortedBy { it.takenAt }
}

/** Inclusive start/end epoch bounds for date and month search fields. */
data class DateRange(val fromTime: Long, val toTime: Long)

fun monthDateRange(year: Int, monthZeroBased: Int): DateRange {
    require(monthZeroBased in 0..11)
    val start = calendarAt(0L).apply {
        clear()
        set(year, monthZeroBased, 1, 0, 0, 0)
    }
    val end = calendarAt(start.timeInMillis).apply { add(Calendar.MONTH, 1) }
    return DateRange(start.timeInMillis, end.timeInMillis - 1L)
}

fun dayDateRange(year: Int, monthZeroBased: Int, day: Int): DateRange {
    val start = calendarAt(0L).apply {
        clear()
        set(year, monthZeroBased, day, 0, 0, 0)
    }
    val end = calendarAt(start.timeInMillis).apply { add(Calendar.DAY_OF_MONTH, 1) }
    return DateRange(start.timeInMillis, end.timeInMillis - 1L)
}

private fun calendarAt(time: Long): Calendar = Calendar.getInstance(TimeZone.getDefault()).apply {
    timeInMillis = time
}

const val TRASH_RECOVERY_DAYS: Long = 30L
const val TRASH_RECOVERY_MILLIS: Long = TRASH_RECOVERY_DAYS * 24L * 60L * 60L * 1000L

fun trashExpiresAt(trashedAt: Long): Long = trashedAt + TRASH_RECOVERY_MILLIS

fun isTrashRecoveryAvailable(trashedAt: Long, now: Long = System.currentTimeMillis()): Boolean =
    trashedAt > 0L && now < trashExpiresAt(trashedAt)

/**
 * Describes an edit without changing the source. The editor applies this to a new bitmap and
 * saves a separate local copy; the original channel message remains untouched.
 */
data class PhotoEdit(
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val rotationDegrees: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val filter: PhotoFilter = PhotoFilter.NONE,
) {
    init {
        require(
            cropLeft.isFinite() && cropTop.isFinite() && cropRight.isFinite() && cropBottom.isFinite() &&
                rotationDegrees.isFinite() && brightness.isFinite() && contrast.isFinite() && saturation.isFinite(),
        )
        require(cropLeft >= 0f && cropTop >= 0f && cropRight <= 1f && cropBottom <= 1f)
        require(cropLeft < cropRight && cropTop < cropBottom)
        require(rotationDegrees % 90f == 0f)
    }
}

enum class PhotoFilter { NONE, MONOCHROME, WARM, COOL, VINTAGE }

/** A saved edit must be a distinct app-owned item, never a replacement for its source row. */
fun isNewEditedCopy(source: MediaItem, candidate: MediaItem): Boolean =
    candidate.isLocalCopy && candidate.id != source.id && candidate.messageId != source.messageId &&
        candidate.localPath != null && candidate.localPath != source.localPath
