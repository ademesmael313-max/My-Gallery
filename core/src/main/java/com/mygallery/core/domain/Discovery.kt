package com.mygallery.core.domain

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.sqrt

/** The small status ring drawn on a photo tile. */
enum class CloudVisualState {
    NONE,
    CLOUD_ONLY,
    DOWNLOADING,
    SAVED_OFFLINE,
}

/** Describes only what is known from the media row; unknown rows do not get a misleading ring. */
fun cloudStateFor(item: MediaItem): CloudVisualState {
    val savedOffline = !item.localPath.isNullOrBlank()
    if (savedOffline) return CloudVisualState.SAVED_OFFLINE
    if (item.downloadState == DownloadState.DOWNLOADING ||
        item.thumbnailDownloadState == DownloadState.DOWNLOADING
    ) return CloudVisualState.DOWNLOADING
    val hasCloudSource = item.remoteUniqueId.isNotBlank() || item.remoteFileId.isNotBlank() ||
        item.tdlibFileId > 0 || item.thumbnailRemoteUniqueId.isNotBlank() ||
        item.thumbnailRemoteFileId.isNotBlank() || item.thumbnailFileId > 0
    return if (hasCloudSource) CloudVisualState.CLOUD_ONLY else CloudVisualState.NONE
}

/** A small RGB sample used by color search. Channels are in the 0..255 range. */
data class RgbColor(
    val red: Int,
    val green: Int,
    val blue: Int,
) {
    init {
        require(red in 0..255 && green in 0..255 && blue in 0..255)
    }
}

/** Broad color families keep palette choices useful even when photos have varied lighting. */
enum class ColorFamily(
    val label: String,
    val red: Int,
    val green: Int,
    val blue: Int,
) {
    RED("Red", 220, 50, 47),
    ORANGE("Orange", 239, 108, 0),
    YELLOW("Yellow", 244, 196, 48),
    GREEN("Green", 46, 160, 90),
    CYAN("Cyan", 32, 178, 170),
    BLUE("Blue", 55, 110, 220),
    PURPLE("Purple", 140, 80, 190),
    PINK("Pink", 220, 90, 150),
    NEUTRAL("Neutral", 128, 128, 128),
}

/** Classifies a sampled color using hue, saturation, and value rather than exact RGB equality. */
fun colorFamilyFor(color: RgbColor): ColorFamily {
    val red = color.red / 255f
    val green = color.green / 255f
    val blue = color.blue / 255f
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val delta = max - min
    val saturation = if (max <= 0f) 0f else delta / max
    if (max < 0.08f || saturation < 0.18f) return ColorFamily.NEUTRAL

    val hue = when {
        delta <= 0.0001f -> 0f
        max == red -> ((green - blue) / delta) % 6f
        max == green -> (blue - red) / delta + 2f
        else -> (red - green) / delta + 4f
    } * 60f
    val normalizedHue = (hue + 360f) % 360f
    return when {
        normalizedHue < 15f || normalizedHue >= 345f -> ColorFamily.RED
        normalizedHue < 45f -> ColorFamily.ORANGE
        normalizedHue < 70f -> ColorFamily.YELLOW
        normalizedHue < 165f -> ColorFamily.GREEN
        normalizedHue < 200f -> ColorFamily.CYAN
        normalizedHue < 255f -> ColorFamily.BLUE
        normalizedHue < 290f -> ColorFamily.PURPLE
        else -> ColorFamily.PINK
    }
}

/** Returns visible photos whose available thumbnail sample belongs to the selected family. */
fun filterPhotosByColor(
    items: List<MediaItem>,
    samples: Map<String, RgbColor>,
    family: ColorFamily,
): List<MediaItem> = items.filter { item ->
    item.kind == MediaKind.PHOTO && !item.isLocked && item.trashedAt == 0L && item.takenAt > 0L &&
        samples[item.id]?.let(::colorFamilyFor) == family
}.sortedWith(compareByDescending<MediaItem> { it.takenAt }.thenByDescending { it.messageId })

/** A lightweight month row for the zoomed-out Year river. */
data class YearRiverBucket(
    val yearMonth: YearMonth,
    val count: Int,
    val itemIds: List<String>,
)

/** Groups visible photos into reverse-chronological month buckets without copying bitmaps. */
fun yearRiverBuckets(
    items: List<MediaItem>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<YearRiverBucket> {
    val comparator = compareByDescending<MediaItem> { it.takenAt }.thenByDescending { it.messageId }
    val visible = items.filter {
        it.kind == MediaKind.PHOTO && !it.isLocked && it.trashedAt == 0L && it.takenAt > 0L
    }.sortedWith(comparator)
    return visible.groupBy { item ->
        YearMonth.from(Instant.ofEpochMilli(item.takenAt).atZone(zone))
    }.entries.sortedByDescending { it.key }.map { (month, monthItems) ->
        YearRiverBucket(
            yearMonth = month,
            count = monthItems.size,
            itemIds = monthItems.map { it.id },
        )
    }
}

/** Square-root scaling keeps small months visible while preserving relative monthly volume. */
fun yearRiverThickness(count: Int, maxCount: Int): Float {
    require(count >= 0 && maxCount >= 0)
    if (count == 0 || maxCount == 0) return 0f
    return sqrt((count.toFloat() / maxCount).coerceIn(0f, 1f)).coerceIn(0f, 1f)
}
