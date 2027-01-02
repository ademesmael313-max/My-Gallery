package com.mygallery.feature.ui.library

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.domain.isVideoActionAllowed
import com.mygallery.core.tdlib.TdlibController
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** File preparation and Android share/save actions shared by single- and multi-selection UI. */
@Singleton
class MediaFileActions @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tdlibController: TdlibController,
) {
    suspend fun prepare(item: MediaItem): File? {
        if (isTimeCapsuleHidden(item.capsuleUntil)) {
            throw SecurityException("This photo is hidden in a time capsule.")
        }
        item.localPath?.let { path ->
            val file = File(path)
            if (isCompleteFile(file, item.byteCount)) return file
        }
        val path = tdlibController.downloadOriginal(item) ?: return null
        return File(path).takeIf { isCompleteFile(it, item.byteCount) }
    }

    private fun isCompleteFile(file: File, expectedSize: Long): Boolean =
        file.isFile && file.length() > 0L &&
            (expectedSize == 0L || file.length() == expectedSize)

    suspend fun share(items: List<MediaItem>, activity: Activity) {
        require(items.isNotEmpty() && items.all { it.kind == MediaKind.PHOTO }) {
            "Select at least one photo to share; unsupported media cannot be included."
        }
        val photos = items
        val files = mutableListOf<File?>()
        for (photo in photos) files += prepare(photo)
        if (files.any { it == null }) {
            throw IllegalStateException("A photo is not available on this device. Try again online.")
        }
        val uris = files.map { file ->
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file!!,
            )
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = photos.first().mimeType.ifBlank { "image/*" }
                putExtra(Intent.EXTRA_STREAM, uris.single())
                putExtra(Intent.EXTRA_TEXT, photos.first().caption)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        activity.startActivity(Intent.createChooser(intent, "Share photos"))
    }

    suspend fun download(items: List<MediaItem>) {
        require(items.isNotEmpty() && items.all { it.kind == MediaKind.PHOTO }) {
            "Select at least one photo to download; unsupported media cannot be included."
        }
        val photos = items
        // Resolve every original before writing any destination, so an unavailable remote file
        // cannot leave a misleading partially prepared batch.
        val prepared = photos.map { item ->
            val file = prepare(item)
                ?: throw IllegalStateException("${item.fileName.ifBlank { "Photo" }} is not available.")
            item to file
        }
        for ((item, file) in prepared) {
            saveToPictures(file, item.fileName.ifBlank { "photo-${item.id}.jpg" }, item.mimeType)
        }
    }

    /** Shares one video without changing the photo-only multi-selection contract. */
    suspend fun shareVideo(item: MediaItem, activity: Activity) {
        requireVideoAction(item)
        val file = prepare(item)
            ?: throw IllegalStateException("The video is not available on this device.")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType.ifBlank { "video/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, item.caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(intent, "Share video"))
    }

    /** Saves one video to Movies/MyGallery without changing photo download behavior. */
    suspend fun saveVideo(item: MediaItem) {
        requireVideoAction(item)
        val file = prepare(item)
            ?: throw IllegalStateException("The video is not available on this device.")
        saveToVideos(
            file = file,
            displayName = item.fileName.ifBlank { "video-${item.id}.mp4" },
            mimeType = item.mimeType.ifBlank { "video/mp4" },
        )
    }

    private fun requireVideoAction(item: MediaItem) {
        require(item.kind == MediaKind.VIDEO) { "This action requires a video." }
        require(isVideoActionAllowed(item)) {
            "This video is not available for sharing or saving."
        }
    }

    private fun saveToVideos(file: File, displayName: String, mimeType: String) {
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.isBlank() || it == "." || it == "..") "video.mp4" else it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/MyGallery")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val destination = resolver.insert(collection, values)
                ?: throw IllegalStateException("Android could not create a video download entry.")
            try {
                resolver.openOutputStream(destination, "w")?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Android could not open the video destination.")
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                val updated = resolver.update(destination, values, null, null)
                if (updated != 1) throw IllegalStateException("Android could not publish the video.")
            } catch (error: Exception) {
                resolver.delete(destination, null, null)
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "MyGallery",
            )
            if (!directory.mkdirs() && !directory.isDirectory) {
                throw IllegalStateException("Android could not create the Movies/MyGallery folder.")
            }
            val destination = File(directory, safeName)
            try {
                file.inputStream().use { input ->
                    FileOutputStream(destination).use { output -> input.copyTo(output) }
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destination.absolutePath),
                    arrayOf(mimeType),
                    null,
                )
            } catch (error: Exception) {
                destination.delete()
                throw error
            }
        }
    }

    private fun saveToPictures(file: File, displayName: String, mimeType: String) {
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.isBlank() || it == "." || it == "..") "photo" else it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { "image/jpeg" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/MyGallery")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val destination = resolver.insert(collection, values)
                ?: throw IllegalStateException("Android could not create a download entry.")
            try {
                resolver.openOutputStream(destination, "w")?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Android could not open the download destination.")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                val updated = resolver.update(destination, values, null, null)
                if (updated != 1) throw IllegalStateException("Android could not publish the download.")
            } catch (error: Exception) {
                resolver.delete(destination, null, null)
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "MyGallery",
            )
            if (!directory.mkdirs() && !directory.isDirectory) {
                throw IllegalStateException("Android could not create the Pictures/MyGallery folder.")
            }
            val destination = File(directory, safeName)
            file.inputStream().use { input ->
                FileOutputStream(destination).use { output -> input.copyTo(output) }
            }
            MediaScannerConnection.scanFile(context, arrayOf(destination.absolutePath), null, null)
        }
    }
}
