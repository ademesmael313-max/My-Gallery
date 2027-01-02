package com.mygallery.core.timeline

import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt

enum class TimelineMode {
    DAY,
    MONTH,
    YEAR,
}

enum class TimelineHeaderKind {
    MONTH,
    DAY,
    YEAR,
}

data class TimelineHeader(
    val key: String,
    val kind: TimelineHeaderKind,
    val date: Long,
)

data class TimelineTile(
    /** The representative photo keeps the same key when the zoom layout changes. */
    val key: String,
    val media: MediaItem,
    val date: Long,
    val count: Int,
)

data class TimelineEntry(
    val key: String,
    val header: TimelineHeader? = null,
    val tile: TimelineTile? = null,
) {
    init {
        require((header == null) != (tile == null)) { "An entry must be a header or a tile" }
    }
}

data class TimelineStickyMarker(
    val entryIndex: Int,
    val header: TimelineHeader,
)

data class TimelineScrubTarget(
    val entryIndex: Int,
    val date: Long,
)

data class TimelineData(
    val entries: List<TimelineEntry>,
    val stickyMarkers: List<TimelineStickyMarker>,
    val tileEntryIndices: List<Int>,
) {
    fun stickyHeaderAt(entryIndex: Int): TimelineHeader? =
        stickyMarkers.lastOrNull { it.entryIndex <= entryIndex }?.header

    fun scrubTarget(fraction: Float): TimelineScrubTarget? {
        if (tileEntryIndices.isEmpty() || fraction.isNaN()) return null
        val position = (fraction.coerceIn(0f, 1f) * (tileEntryIndices.lastIndex)).roundToInt()
        val entryIndex = tileEntryIndices[position]
        return TimelineScrubTarget(entryIndex, entries[entryIndex].tile?.date ?: 0L)
    }
}

/**
 * Builds a reverse-chronological timeline without composing or copying photo bitmaps.
 * DAY shows photos, MONTH shows one representative tile per day, and YEAR shows one per month.
 */
fun buildTimeline(
    items: List<MediaItem>,
    mode: TimelineMode,
    zone: ZoneId = ZoneId.systemDefault(),
): TimelineData {
    val comparator = compareByDescending<MediaItem> { it.takenAt }.thenByDescending { it.messageId }
    // Room metadata is already reverse chronological. Avoid re-sorting thousands of rows on
    // every page while retaining the pure function's ordering guarantee for other callers.
    val sorted = if (items.indices.all { index ->
        index == items.lastIndex || comparator.compare(items[index], items[index + 1]) <= 0
    }) {
        items
    } else {
        items.sortedWith(comparator)
    }
    val entries = mutableListOf<TimelineEntry>()
    val stickyMarkers = mutableListOf<TimelineStickyMarker>()

    fun addHeader(key: String, kind: TimelineHeaderKind, date: Long, sticky: Boolean) {
        val header = TimelineHeader(key, kind, date)
        if (sticky) stickyMarkers += TimelineStickyMarker(entries.size, header)
        entries += TimelineEntry(key = key, header = header)
    }

    fun addTile(item: MediaItem, date: Long, count: Int) {
        entries += TimelineEntry(
            key = "media:${item.id}",
            tile = TimelineTile(
                key = "media:${item.id}",
                media = item,
                date = date,
                count = count,
            ),
        )
    }

    when (mode) {
        TimelineMode.DAY -> {
            var currentMonth: YearMonth? = null
            var currentDay: LocalDate? = null
            for (item in sorted) {
                val date = localDate(item.takenAt, zone)
                val month = YearMonth.from(date)
                if (month != currentMonth) {
                    addHeader("month:$month", TimelineHeaderKind.MONTH, month.startDate(zone), true)
                    currentMonth = month
                    currentDay = null
                }
                if (date != currentDay) {
                    addHeader("day:$date", TimelineHeaderKind.DAY, date.startDate(zone), false)
                    currentDay = date
                }
                addTile(item, item.takenAt, 1)
            }
        }

        TimelineMode.MONTH -> {
            for ((month, monthItems) in sorted.groupBy { YearMonth.from(localDate(it.takenAt, zone)) }) {
                addHeader("month:$month", TimelineHeaderKind.MONTH, month.startDate(zone), true)
                for ((day, dayItems) in monthItems.groupBy { localDate(it.takenAt, zone) }) {
                    addTile(dayItems.first(), day.startDate(zone), dayItems.size)
                }
            }
        }

        TimelineMode.YEAR -> {
            for ((year, yearItems) in sorted.groupBy { localDate(it.takenAt, zone).year }) {
                addHeader(
                    key = "year:$year",
                    kind = TimelineHeaderKind.YEAR,
                    date = LocalDate.of(year, 1, 1).startDate(zone),
                    sticky = true,
                )
                for ((month, monthItems) in yearItems.groupBy {
                    YearMonth.from(localDate(it.takenAt, zone))
                }) {
                    addTile(monthItems.first(), month.startDate(zone), monthItems.size)
                }
            }
        }
    }

    return TimelineData(
        entries = entries,
        stickyMarkers = stickyMarkers,
        tileEntryIndices = entries.indices.filter { entries[it].tile != null },
    )
}

fun TimelineMetadata.toPlaceholderMedia(): MediaItem = MediaItem(
    id = id,
    chatId = 0L,
    messageId = messageId,
    takenAt = takenAt,
    width = 0,
    height = 0,
    localPath = localPath,
    remoteUniqueId = remoteUniqueId,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    mimeType = "",
    byteCount = 0L,
    kind = kind,
    downloadState = downloadState,
    minithumbnail = minithumbnail,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteUniqueId = thumbnailRemoteUniqueId,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailDownloadState = thumbnailDownloadState,
    duration = duration,
    isPlaceholder = true,
)

fun MediaItem.toTimelineMetadata(): TimelineMetadata = TimelineMetadata(
    id = id,
    messageId = messageId,
    takenAt = takenAt,
    localPath = localPath,
    downloadState = downloadState,
    remoteUniqueId = remoteUniqueId,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteUniqueId = thumbnailRemoteUniqueId,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailDownloadState = thumbnailDownloadState,
    minithumbnail = minithumbnail,
    kind = kind,
    duration = duration,
)

fun localDate(timestamp: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

fun LocalDate.startDate(zone: ZoneId): Long =
    atStartOfDay(zone).toInstant().toEpochMilli()

fun YearMonth.startDate(zone: ZoneId): Long = atDay(1).startDate(zone)

fun timelineModeForZoom(zoom: Float): TimelineMode = when {
    zoom < 0.34f -> TimelineMode.DAY
    zoom < 0.67f -> TimelineMode.MONTH
    else -> TimelineMode.YEAR
}

fun timelineZoomForMode(mode: TimelineMode): Float = when (mode) {
    TimelineMode.DAY -> 0f
    TimelineMode.MONTH -> 0.5f
    TimelineMode.YEAR -> 1f
}

/** Continuous tile size in dp; the lazy grid only recomposes visible tiles. */
fun timelineTileSizeDp(zoom: Float): Float {
    val value = zoom.coerceIn(0f, 1f)
    return 72f + (176f - 72f) * value
}
