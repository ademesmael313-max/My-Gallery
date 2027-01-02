package com.mygallery.feature.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.formatVideoDuration
import com.mygallery.feature.R
import com.mygallery.core.domain.MediaKind
import java.io.File

@Composable
fun MediaImage(
    item: MediaItem,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    showCloudStatus: Boolean = false,
) {
    val fullPath = item.localPath
    val thumbnailPath = item.thumbnailPath ?: fullPath
    var thumbnailFailed by remember(thumbnailPath) { mutableStateOf(false) }
    var fullFailed by remember(fullPath) { mutableStateOf(false) }
    val miniature = remember(item.minithumbnail) { decodeMinithumbnail(item.minithumbnail) }
    val defaultDescription = if (item.kind == MediaKind.VIDEO) {
        stringResource(R.string.video_thumbnail)
    } else {
        stringResource(R.string.photo_thumbnail)
    }
    val description = contentDescription ?: item.caption.ifBlank { defaultDescription }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        // The lowest layer is always present when the cloud provider supplied minithumbnail bytes.
        // It remains visible while either network file is decoding or downloading.
        if (miniature != null) {
            Image(
                bitmap = miniature.asImageBitmap(),
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (miniature == null && item.kind != MediaKind.VIDEO) {
            Icon(
                imageVector = Icons.Default.Photo,
                contentDescription = if (thumbnailPath == null && fullPath == null) {
                    description
                } else {
                    null
                },
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (thumbnailPath != null && thumbnailPath != fullPath && !thumbnailFailed) {
            AsyncImage(
                model = File(thumbnailPath),
                contentDescription = if (fullPath == null) description else null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
                onError = { thumbnailFailed = true },
                onSuccess = { thumbnailFailed = false },
            )
        }

        if (fullPath != null && !fullFailed) {
            AsyncImage(
                model = File(fullPath),
                contentDescription = description,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
                onError = { fullFailed = true },
                onSuccess = { fullFailed = false },
            )
        }

        if (showCloudStatus) {
            CloudStatusRing(
                item = item,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
            )
        }

        if (item.kind == MediaKind.VIDEO) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                )
            }
            if (item.duration > 0L) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(
                            Color.Black.copy(alpha = 0.65f),
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = formatVideoDuration(item.duration),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private fun decodeMinithumbnail(value: String): Bitmap? {
    if (value.isBlank()) return null
    return try {
        val bytes = Base64.decode(value, Base64.DEFAULT)
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let(::blurBitmap)
    } catch (error: IllegalArgumentException) {
        null
    }
}

/** A tiny 3×3 box blur, cheap enough for the <=40px TDLib miniatures. */
private fun blurBitmap(source: Bitmap): Bitmap {
    val width = source.width
    val height = source.height
    if (width == 0 || height == 0) return source
    val input = IntArray(width * height)
    source.getPixels(input, 0, width, 0, 0, width, height)
    val output = IntArray(input.size)
    for (y in 0 until height) {
        for (x in 0 until width) {
            var alpha = 0
            var red = 0
            var green = 0
            var blue = 0
            var samples = 0
            for (dy in -1..1) {
                val sampleY = (y + dy).coerceIn(0, height - 1)
                for (dx in -1..1) {
                    val sampleX = (x + dx).coerceIn(0, width - 1)
                    val pixel = input[sampleY * width + sampleX]
                    alpha += AndroidColor.alpha(pixel)
                    red += AndroidColor.red(pixel)
                    green += AndroidColor.green(pixel)
                    blue += AndroidColor.blue(pixel)
                    samples++
                }
            }
            output[y * width + x] = ((alpha / samples) shl 24) or
                ((red / samples) shl 16) or
                ((green / samples) shl 8) or
                (blue / samples)
        }
    }
    val blurred = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    blurred.setPixels(output, 0, width, 0, 0, width, height)
    source.recycle()
    return blurred
}
