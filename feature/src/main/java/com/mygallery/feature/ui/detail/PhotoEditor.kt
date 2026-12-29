package com.mygallery.feature.ui.detail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.PhotoEdit
import com.mygallery.core.domain.PhotoFilter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** Renders edits into a separate app-owned file; it never overwrites the source bitmap. */
@Singleton
class PhotoEditor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun saveCopy(item: MediaItem, edit: PhotoEdit): MediaItem = withContext(Dispatchers.IO) {
        val sourcePath = item.localPath
            ?: throw IllegalStateException("Download the original photo before editing it.")
        val source = BitmapFactory.decodeFile(sourcePath)
            ?: throw IllegalStateException("The original photo could not be decoded.")
        try {
            val left = (source.width * edit.cropLeft).roundToInt().coerceIn(0, source.width - 1)
            val top = (source.height * edit.cropTop).roundToInt().coerceIn(0, source.height - 1)
            val right = (source.width * edit.cropRight).roundToInt()
                .coerceIn(left + 1, source.width)
            val bottom = (source.height * edit.cropBottom).roundToInt()
                .coerceIn(top + 1, source.height)
            var rendered = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            if (edit.rotationDegrees % 360f != 0f) {
                val rotated = Bitmap.createBitmap(
                    rendered,
                    0,
                    0,
                    rendered.width,
                    rendered.height,
                    Matrix().apply { postRotate(edit.rotationDegrees) },
                    true,
                )
                if (rotated !== rendered) rendered.recycle()
                rendered = rotated
            }
            val adjusted = Bitmap.createBitmap(
                rendered.width,
                rendered.height,
                Bitmap.Config.ARGB_8888,
            )
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(colorMatrix(edit))
            }
            Canvas(adjusted).drawBitmap(rendered, 0f, 0f, paint)
            if (rendered !== source) rendered.recycle()
            rendered = adjusted

            val directory = File(context.filesDir, "edited-copies").apply { mkdirs() }
            val baseName = item.fileName.substringBeforeLast('.', item.fileName.ifBlank { "photo" })
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.', '_')
                .take(80)
                .ifEmpty { "photo" }
            val uniqueId = UUID.randomUUID()
            val output = File(directory, "${baseName}-edited-$uniqueId.jpg")
            try {
                FileOutputStream(output).use { stream ->
                    if (!rendered.compress(Bitmap.CompressFormat.JPEG, 96, stream)) {
                        throw IllegalStateException("The edited photo could not be encoded.")
                    }
                }
                copyExif(sourcePath, output.absolutePath)
            } catch (error: Exception) {
                output.delete()
                throw error
            }
            val messageId = -((uniqueId.mostSignificantBits and Long.MAX_VALUE).let {
                if (it == 0L) 1L else it
            })
            item.copy(
                id = "local:$uniqueId",
                messageId = messageId,
                width = rendered.width,
                height = rendered.height,
                localPath = output.absolutePath,
                remoteFileId = "",
                tdlibFileId = 0,
                mimeType = "image/jpeg",
                byteCount = output.length(),
                kind = MediaKind.PHOTO,
                downloadState = DownloadState.DOWNLOADED,
                albumId = 0L,
                editDate = System.currentTimeMillis(),
                minithumbnail = "",
                minithumbnailWidth = 0,
                minithumbnailHeight = 0,
                thumbnailPath = null,
                thumbnailRemoteFileId = "",
                thumbnailFileId = 0,
                thumbnailWidth = 0,
                thumbnailHeight = 0,
                thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
                fileName = output.name,
                // Keep the source warning honest when editing a compressed Telegram photo.
                isCompressedPhoto = item.isCompressedPhoto,
                isFavorite = false,
                isLocalCopy = true,
                smartLabels = emptyList(),
                smartText = "",
                smartIndexedAt = 0L,
                smartStatus = "PENDING",
                smartAttempts = 0,
                smartNextAttemptAt = 0L,
                smartError = "",
            )
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    private fun colorMatrix(edit: PhotoEdit): ColorMatrix {
        val result = ColorMatrix()
        val contrast = edit.contrast.coerceIn(0.1f, 3f)
        val brightness = (edit.brightness * 255f).coerceIn(-255f, 255f)
        result.set(
            floatArrayOf(
                contrast, 0f, 0f, 0f, brightness + 128f * (1f - contrast),
                0f, contrast, 0f, 0f, brightness + 128f * (1f - contrast),
                0f, 0f, contrast, 0f, brightness + 128f * (1f - contrast),
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val saturation = when (edit.filter) {
            PhotoFilter.NONE -> edit.saturation
            PhotoFilter.MONOCHROME -> 0f
            PhotoFilter.WARM -> edit.saturation * 1.1f
            PhotoFilter.COOL -> edit.saturation * 0.9f
            PhotoFilter.VINTAGE -> edit.saturation * 0.65f
        }.coerceIn(0f, 2f)
        result.postConcat(ColorMatrix().apply { setSaturation(saturation) })
        if (edit.filter == PhotoFilter.WARM || edit.filter == PhotoFilter.VINTAGE) {
            result.postConcat(ColorMatrix().apply { setScale(1.08f, 1f, 0.92f, 1f) })
        } else if (edit.filter == PhotoFilter.COOL) {
            result.postConcat(ColorMatrix().apply { setScale(0.92f, 1f, 1.08f, 1f) })
        }
        return result
    }

    private fun copyExif(sourcePath: String, destinationPath: String) {
        val tags = listOf(
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
        )
        try {
            val source = ExifInterface(sourcePath)
            val destination = ExifInterface(destinationPath)
            tags.forEach { tag ->
                source.getAttribute(tag)?.let { destination.setAttribute(tag, it) }
            }
            destination.saveAttributes()
        } catch (error: Exception) {
            // Editing still succeeds if a source uses an unsupported EXIF representation.
        }
    }
}
