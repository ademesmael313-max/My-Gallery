package com.mygallery.core.viewer

import kotlin.math.abs
import kotlin.math.min

const val MIN_VIEWER_ZOOM = 1f
const val MAX_VIEWER_ZOOM = 5f

/** Clamp gesture input without allowing NaN or infinity to reach an animation. */
fun clampViewerZoom(value: Float): Float {
    if (value.isNaN()) return MIN_VIEWER_ZOOM
    return value.coerceIn(MIN_VIEWER_ZOOM, MAX_VIEWER_ZOOM)
}

fun clamp01(value: Float): Float {
    if (value.isNaN()) return 0f
    return value.coerceIn(0f, 1f)
}

/**
 * Converts an overscroll distance into a bounded, continuous resistance. The derivative at zero
 * is one, so a small drag does not jump; large drags approach [limit] instead of escaping.
 */
fun rubberBand(value: Float, limit: Float = 120f): Float {
    if (!value.isFinite() || value == 0f) return 0f
    val safeLimit = if (limit.isFinite() && limit > 0f) limit else 120f
    val sign = if (value < 0f) -1f else 1f
    val distance = abs(value)
    val ratio = distance / safeLimit
    val resisted = when {
        !ratio.isFinite() -> safeLimit
        ratio <= 1f -> distance / (1f + ratio)
        else -> safeLimit / (1f + 1f / ratio)
    }
    return sign * resisted
}

/** Keep a pager inside its usable range, with resistance only at the two outer edges. */
fun resistPagerOffset(
    offset: Float,
    width: Float,
    canPrevious: Boolean,
    canNext: Boolean,
): Float {
    if (!offset.isFinite() || !width.isFinite() || width <= 0f) return 0f
    val lower = if (canNext) -width else 0f
    val upper = if (canPrevious) width else 0f
    val resisted = when {
        offset < lower -> lower - rubberBand(lower - offset, width * 0.25f)
        offset > upper -> upper + rubberBand(offset - upper, width * 0.25f)
        else -> offset
    }
    return if (resisted.isFinite()) resisted else offset
}

/**
 * Returns -1 for previous, 1 for next, and 0 to spring back. Velocity can complete a short
 * swipe, while a slower drag must cross the distance threshold.
 */
fun pagerDirection(
    offset: Float,
    width: Float,
    velocityX: Float,
    canPrevious: Boolean,
    canNext: Boolean,
): Int {
    if (!offset.isFinite() || !width.isFinite() || width <= 0f) return 0
    val velocity = if (velocityX.isFinite()) velocityX else 0f
    return when {
        velocity < -700f && canNext -> 1
        velocity > 700f && canPrevious -> -1
        offset < -width * 0.22f && canNext -> 1
        offset > width * 0.22f && canPrevious -> -1
        else -> 0
    }
}

fun dismissScale(progress: Float): Float = 1f - 0.28f * clamp01(progress)

/** Resistance for panning a zoomed image beyond its usable bounds. */
fun resistPan(value: Float, limit: Float): Float {
    if (!value.isFinite()) return 0f
    val safeLimit = if (limit.isFinite() && limit > 0f) limit else 0f
    if (safeLimit == 0f) return 0f
    val sign = if (value < 0f) -1f else 1f
    val distance = abs(value)
    if (distance <= safeLimit) return value
    val resisted = safeLimit + rubberBand(distance - safeLimit, safeLimit)
    return sign * if (resisted.isFinite()) resisted else Float.MAX_VALUE
}

/** A short fling preview; the spring animation supplies the actual momentum and settling. */
fun panFlingTarget(value: Float, velocity: Float, limit: Float): Float {
    if (!value.isFinite()) return 0f
    val safeVelocity = if (velocity.isFinite()) velocity else 0f
    val safeLimit = if (limit.isFinite() && limit > 0f) limit else 0f
    return (value + safeVelocity * 0.22f).coerceIn(-safeLimit, safeLimit)
}

/** Load only a small neighborhood around the selected photo, including both swipe directions. */
fun viewerWindow(ids: List<String>, currentId: String, radius: Int = 2): List<String> {
    if (ids.isEmpty()) return listOf(currentId)
    val currentIndex = ids.indexOf(currentId)
    if (currentIndex < 0) return listOf(currentId)
    val safeRadius = radius.coerceAtLeast(0).toLong()
    val start = (currentIndex.toLong() - safeRadius).coerceIn(0L, ids.lastIndex.toLong()).toInt()
    val end = (currentIndex.toLong() + safeRadius).coerceIn(0L, ids.lastIndex.toLong()).toInt()
    return ids.subList(start, end + 1)
}

/** Fit a photo into a viewer without changing its aspect ratio. */
fun fitViewerSize(
    maxWidth: Float,
    maxHeight: Float,
    photoWidth: Int,
    photoHeight: Int,
): Pair<Float, Float> {
    if (!maxWidth.isFinite() || !maxHeight.isFinite() || maxWidth <= 0f || maxHeight <= 0f) {
        return 0f to 0f
    }
    val aspect = if (photoWidth > 0 && photoHeight > 0) {
        photoWidth.toFloat() / photoHeight.toFloat()
    } else {
        1f
    }
    val width = min(maxWidth, maxHeight * aspect).coerceAtLeast(0f)
    return width to width / aspect
}

/** Average opaque ARGB pixels for a cheap, bounded ambient-color sample. */
fun averageArgb(pixels: IntArray): Int? {
    if (pixels.isEmpty()) return null
    var count = 0L
    var red = 0L
    var green = 0L
    var blue = 0L
    pixels.forEach { pixel ->
        val alpha = (pixel ushr 24) and 0xff
        if (alpha != 0) {
            count++
            red += (pixel ushr 16) and 0xff
            green += (pixel ushr 8) and 0xff
            blue += pixel and 0xff
        }
    }
    if (count == 0L) return null
    val opaqueBlack = 0xff000000.toInt()
    return opaqueBlack or
        (((red / count).toInt() and 0xff) shl 16) or
        (((green / count).toInt() and 0xff) shl 8) or
        ((blue / count).toInt() and 0xff)
}
