package com.mygallery.feature.ui.detail

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.viewer.averageArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A small, darkened average of the current photo, cross-faded when the page changes. */
@Composable
fun rememberAmbientColor(item: MediaItem?): Color {
    val animationsEnabled = rememberAnimationsEnabled()
    var sampledColor by remember { mutableStateOf<Color?>(null) }
    val id = item?.id
    val fullPath = item?.localPath
    val thumbnailPath = item?.thumbnailPath
    val miniature = item?.minithumbnail

    LaunchedEffect(id, fullPath, thumbnailPath, miniature) {
        val argb = withContext(Dispatchers.IO) {
            decodeFileColor(fullPath) ?: decodeFileColor(thumbnailPath) ?: decodeMiniatureColor(miniature)
        }
        sampledColor = argb?.let(::colorFromArgb)?.let(::darken) ?: Color.Black
    }

    val target = sampledColor ?: Color.Black
    return animateColorAsState(
        targetValue = target,
        animationSpec = colorMotionSpec(animationsEnabled),
        label = "ambientPhotoColor",
    ).value
}

private fun darken(color: Color): Color = Color(
    red = color.red * 0.32f,
    green = color.green * 0.32f,
    blue = color.blue * 0.32f,
    alpha = 1f,
)

private fun colorFromArgb(argb: Int): Color = Color(
    red = ((argb ushr 16) and 0xff) / 255f,
    green = ((argb ushr 8) and 0xff) / 255f,
    blue = (argb and 0xff) / 255f,
    alpha = 1f,
)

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
        averageArgb(bitmap.toPixels())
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
            averageArgb(bitmap.toPixels())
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
    // Decode at most roughly a 256px edge, even for malicious or corrupt dimensions. Use Long
    // arithmetic so a large image size cannot overflow the sample-size calculation.
    while (sample < (1 shl 24) && largest.toLong() / (sample.toLong() * 2L) >= 256L) {
        sample *= 2
    }
    return sample
}

private fun Bitmap.toPixels(): IntArray {
    if (width <= 0 || height <= 0 || width.toLong() * height > 1_000_000L) return IntArray(0)
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return pixels
}
