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

private const val PREVIEW_MAX_DIMENSION = 1_200

/** Renders edits into a separate app-owned file; it never overwrites the source bitmap. */
@Singleton
class PhotoEditor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /**
     * Renders an in-memory preview using the same transformation as [saveCopy]. No output file is
     * created here. The caller owns and must recycle the returned bitmap when it is no longer used.
     */
    suspend fun renderPreview(item: MediaItem, edit: PhotoEdit): Bitmap = withContext(Dispatchers.IO) {
        val sourcePath = item.localPath
            ?: throw IllegalStateException("Download the original photo before editing it.")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourcePath, bounds)
        val source = BitmapFactory.decodeFile(
            sourcePath,
            BitmapFactory.Options().apply {
                inSampleSize = previewSampleSize(bounds.outWidth, bounds.outHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: throw IllegalStateException("The original photo could not be decoded.")
        try {
            renderEditedBitmap(source, edit)
        } finally {
            if (!source.isRecycled) source.recycle()
        }
    }

    /** Saves a new JPEG and returns a new MediaItem; the source item and source file are untouched. */
    suspend fun saveCopy(item: MediaItem, edit: PhotoEdit): MediaItem = withContext(Dispatchers.IO) {
        val sourcePath = item.localPath
            ?: throw IllegalStateException("Download the original photo before editing it.")
        val source = BitmapFactory.decodeFile(sourcePath)
            ?: throw IllegalStateException("The original photo could not be decoded.")
        var rendered: Bitmap? = null
        try {
            val editedBitmap = renderEditedBitmap(source, edit)
            rendered = editedBitmap

            val directory = File(context.filesDir, "edited-copies").apply { mkdirs() }
            val baseName = item.fileName.substringBeforeLast('.', item.fileName.ifBlank { "photo" })
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.', '_')
                .take(80)
                .ifEmpty { "photo" }
            val uniqueId = UUID.randomUUID()
            val output = File(directory, "${baseName}-edited-$uniqueId.jpg")
            var createdOutput = false
            try {
                if (output.absolutePath == sourcePath || output.exists()) {
                    throw IllegalStateException("An edited copy cannot overwrite an existing file.")
                }
                createdOutput = output.createNewFile()
                if (!createdOutput) {
                    throw IllegalStateException("The edited copy file already exists.")
                }
                FileOutputStream(output).use { stream ->
                    if (!editedBitmap.compress(Bitmap.CompressFormat.JPEG, 96, stream)) {
                        throw IllegalStateException("The edited photo could not be encoded.")
                    }
                }
                copyExif(sourcePath, output.absolutePath)
            } catch (error: Exception) {
                if (createdOutput) output.delete()
                throw error
            }
            val messageId = -((uniqueId.mostSignificantBits and Long.MAX_VALUE).let {
                if (it == 0L) 1L else it
            })
            item.copy(
                id = "local:$uniqueId",
                messageId = messageId,
                width = editedBitmap.width,
                height = editedBitmap.height,
                localPath = output.absolutePath,
                remoteUniqueId = "",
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
                thumbnailRemoteUniqueId = "",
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
            rendered?.let { bitmap ->
                if (bitmap !== source && !bitmap.isRecycled) bitmap.recycle()
            }
            if (!source.isRecycled) source.recycle()
        }
    }

    /** Applies all edits to a new bitmap. The source is only read and is owned by the caller. */
    private fun renderEditedBitmap(source: Bitmap, edit: PhotoEdit): Bitmap {
        val left = (source.width * edit.cropLeft).roundToInt().coerceIn(0, source.width - 1)
        val top = (source.height * edit.cropTop).roundToInt().coerceIn(0, source.height - 1)
        val right = (source.width * edit.cropRight).roundToInt()
            .coerceIn(left + 1, source.width)
        val bottom = (source.height * edit.cropBottom).roundToInt()
            .coerceIn(top + 1, source.height)
        var cropped: Bitmap? = null
        var transformed: Bitmap? = null
        var adjusted: Bitmap? = null
        var completed = false
        try {
            val croppedBitmap = Bitmap.createBitmap(
                source,
                left,
                top,
                right - left,
                bottom - top,
            )
            cropped = croppedBitmap
            val transformedBitmap = if (edit.rotationDegrees % 360f != 0f) {
                Bitmap.createBitmap(
                    croppedBitmap,
                    0,
                    0,
                    croppedBitmap.width,
                    croppedBitmap.height,
                    Matrix().apply { postRotate(edit.rotationDegrees) },
                    true,
                )
            } else {
                croppedBitmap
            }
            transformed = transformedBitmap
            val result = Bitmap.createBitmap(
                transformedBitmap.width,
                transformedBitmap.height,
                Bitmap.Config.ARGB_8888,
            )
            adjusted = result
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(colorMatrix(edit))
            }
            Canvas(result).drawBitmap(transformedBitmap, 0f, 0f, paint)
            completed = true
            return result
        } finally {
            if (!completed) {
                adjusted?.let { if (!it.isRecycled) it.recycle() }
            }
            transformed?.let { bitmap ->
                if (bitmap !== cropped && bitmap !== source && !bitmap.isRecycled) bitmap.recycle()
            }
            cropped?.let { bitmap ->
                if (bitmap !== source && !bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    private fun previewSampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        val largestDimension = maxOf(width, height)
        var sampleSize = 1
        while (sampleSize <= 1_024 && largestDimension / sampleSize > PREVIEW_MAX_DIMENSION) {
            sampleSize *= 2
        }
        return sampleSize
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
