package com.mygallery.feature.ui.discovery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.RgbColor
import com.mygallery.core.viewer.averageArgb

private const val SAMPLE_EDGE = 64
private const val MAX_SAMPLE_PIXELS = 16_384

/** Samples only tiny thumbnails or a bounded downsample of a full photo, never on the UI thread. */
internal fun samplePhotoColor(item: MediaItem): RgbColor? {
    if (item.kind != MediaKind.PHOTO) return null
    val argb = decodeFileColor(item.thumbnailPath)
        ?: decodeMiniatureColor(item.minithumbnail)
        ?: decodeFileColor(item.localPath)
        ?: return null
    return RgbColor(
        red = (argb ushr 16) and 0xff,
        green = (argb ushr 8) and 0xff,
        blue = argb and 0xff,
    )
}

private fun decodeFileColor(path: String?): Int? {
    if (path.isNullOrBlank()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    val bitmap = BitmapFactory.decodeFile(path, options) ?: return null
    return try {
        averageArgb(bitmap.pixels())
    } finally {
        bitmap.recycle()
    }
}

private fun decodeMiniatureColor(value: String?): Int? {
    if (value.isNullOrBlank()) return null
    return try {
        val bytes = Base64.decode(value, Base64.DEFAULT)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        try {
            averageArgb(bitmap.pixels())
        } finally {
            bitmap.recycle()
        }
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun sampleSize(width: Int, height: Int): Int {
    var sample = 1
    val largest = maxOf(width, height)
    while (sample < (1 shl 24) && largest.toLong() / (sample.toLong() * 2L) >= SAMPLE_EDGE) {
        sample *= 2
    }
    return sample
}

private fun Bitmap.pixels(): IntArray {
    if (width <= 0 || height <= 0 || width.toLong() * height > MAX_SAMPLE_PIXELS) return IntArray(0)
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return pixels
}
