package com.mygallery.feature.ui.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mygallery.core.domain.CacheCleanupCandidate
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.PortableArchive
import com.mygallery.core.domain.PortableArchiveCodec
import com.mygallery.core.domain.PortableMedia
import com.mygallery.core.domain.StorageInsights
import com.mygallery.core.domain.buildAlbums
import com.mygallery.core.domain.buildStorageInsights
import com.mygallery.core.domain.planCacheCleanup
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.data.repository.GalleryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class PortableExportResult(
    val archive: SavedMessagesArchive,
    val photoCount: Int,
    val archiveBytes: Long,
)

data class PortableRestoreResult(
    val photoCount: Int,
    val customAlbumCount: Int,
)

data class CacheCleanupResult(
    val deletedFiles: Int,
    val deletedBytes: Long,
    val remainingBytes: Long,
    val overLimit: Boolean,
)

/** Android file/TDLib integration for the pure portable archive and utility rules. */
@Singleton
class PortableLibraryManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: GalleryRepository,
    private val tdlibController: TdlibController,
    private val customAlbumStore: CustomAlbumStore,
) {
    private val preferences = context.getSharedPreferences("phase11-utilities", Context.MODE_PRIVATE)

    suspend fun exportLibrary(onProgress: suspend (Int) -> Unit = {}): PortableExportResult =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val sourceItems = repository.itemsForPortableExport()
                .filter { it.kind == MediaKind.PHOTO && !it.isLocked && it.trashedAt == 0L }
                .distinctBy { it.id }
            require(sourceItems.isNotEmpty()) { "There are no visible photos to export." }
            val portableItems = mutableListOf<PortableMedia>()
            var uncompressed = 0L
            sourceItems.forEachIndexed { index, item ->
                onProgress((index * 70 / sourceItems.size).coerceIn(0, 69))
                val remaining = PortableArchiveCodec.DEFAULT_MAX_UNCOMPRESSED_BYTES - uncompressed
                require(remaining > 0L) { "The portable library exceeds the extraction limit." }
                val bytes = readSourceBytes(item, remaining)
                require(PortableArchiveCodec.isUsableImageBytes(bytes)) {
                    "${item.fileName.ifBlank { item.id }} is not a usable image."
                }
                verifyImageDecodable(bytes)
                uncompressed = Math.addExact(uncompressed, bytes.size.toLong())
                portableItems += PortableMedia(
                    item = item.copy(byteCount = bytes.size.toLong()),
                    bytes = bytes,
                    sha256 = PortableArchiveCodec.sha256(bytes),
                )
            }
            onProgress(75)
            val exportedIds = portableItems.map { it.item.id }.toSet()
            val customAlbums = customAlbumStore.albums().map { album ->
                album.copy(itemIds = album.itemIds.filter { it in exportedIds })
            }
            val albums = (buildAlbums(portableItems.map { it.item }, now = now, includeCapsules = true) +
                customAlbums).distinctBy { it.id }
            val archiveId = PortableArchiveCodec.archiveId(portableItems, albums)
            val archive = PortableArchive(archiveId, now, portableItems, albums)
            val stagingDirectory = File(context.filesDir, "portable-library/staging").apply { mkdirs() }
            val staging = File(stagingDirectory, "$archiveId-${UUID.randomUUID()}.zip")
            FileOutputStream(staging).use { output -> PortableArchiveCodec.write(archive, output) }
            require(staging.length() <= PortableArchiveCodec.DEFAULT_MAX_ARCHIVE_BYTES) {
                "The compressed portable archive is too large."
            }
            val archiveSha256 = PortableArchiveCodec.sha256(staging)
            val archiveBytes = staging.length()
            // Verify the actual bytes on disk, not only the in-memory manifest.
            val verified = PortableArchiveCodec.read(staging)
            require(verified.archiveId == archiveId && verified.items.size == portableItems.size) {
                "The staged portable archive did not round-trip."
            }
            require(verified.items.indices.all { index ->
                val expected = portableItems[index]
                val actual = verified.items[index]
                expected.item.id == actual.item.id && expected.sha256 == actual.sha256 &&
                    expected.item.remoteUniqueId == actual.item.remoteUniqueId &&
                    expected.item.remoteFileId == actual.item.remoteFileId &&
                    expected.item.thumbnailRemoteUniqueId == actual.item.thumbnailRemoteUniqueId &&
                    expected.item.thumbnailRemoteFileId == actual.item.thumbnailRemoteFileId &&
                    expected.bytes.contentEquals(actual.bytes)
            }) { "The staged archive bytes changed during verification." }
            onProgress(85)
            val uploaded = tdlibController.uploadSavedMessagesArchive(
                staging.absolutePath,
                archiveId,
                archiveSha256,
            )
            require(uploaded.reference.archiveId == archiveId && uploaded.reference.sha256 == archiveSha256) {
                "Saved Messages returned a different archive identity."
            }
            onProgress(100)
            staging.delete()
            PortableExportResult(uploaded, portableItems.size, archiveBytes)
        }

    suspend fun listArchives(): List<SavedMessagesArchive> = withContext(Dispatchers.IO) {
        tdlibController.listSavedMessagesArchives()
    }

    /** Verifies the complete archive and every image before importing any restored row. */
    suspend fun restoreArchive(archive: SavedMessagesArchive): PortableRestoreResult =
        withContext(Dispatchers.IO) {
            val downloaded = File(tdlibController.downloadSavedMessagesArchive(archive))
            try {
                require(downloaded.isFile && downloaded.length() > 0L) { "The archive download is empty." }
                if (archive.byteCount > 0L) require(downloaded.length() == archive.byteCount) {
                    "The downloaded archive size does not match."
                }
                require(PortableArchiveCodec.sha256(downloaded) == archive.reference.sha256) {
                    "The downloaded archive SHA-256 does not match its marker."
                }
                val portable = PortableArchiveCodec.read(downloaded)
                require(portable.archiveId == archive.reference.archiveId) {
                    "The archive manifest ID does not match its marker."
                }
                val dimensions = portable.items.map { verifyImageDecodable(it.bytes) }

                val identities = portable.items.associate { media ->
                    val identity = PortableArchiveCodec.sha256(
                        "${portable.archiveId}:${media.item.id}".toByteArray(Charsets.UTF_8),
                    ).take(24)
                    media.item.id to identity
                }
                val restoredIds = identities.mapValues { (originalId, identity) ->
                    "portable:${portable.archiveId}:$identity"
                }
                val restoredItems = portable.items.mapIndexed { index, media ->
                    val identity = identities.getValue(media.item.id)
                    val restoredId = restoredIds.getValue(media.item.id)
                    val messageId = negativeMessageId("${portable.archiveId}:${media.item.id}")
                    val extension = imageExtension(media.bytes, media.item.mimeType)
                    val fileName = "photo-$index-$identity.$extension"
                    val (width, height) = dimensions[index]
                    media.item.copy(
                        id = restoredId,
                        chatId = 0L,
                        messageId = messageId,
                        width = width,
                        height = height,
                        localPath = File(
                            File(context.filesDir, "portable-library/media/${portable.archiveId}"),
                            fileName,
                        ).absolutePath,
                        // Keep the authenticated identities for a later verified download if the
                        // restored bytes are missing. They are not native file IDs.
                        remoteUniqueId = media.item.remoteUniqueId,
                        remoteFileId = media.item.remoteFileId,
                        tdlibFileId = 0,
                        byteCount = media.bytes.size.toLong(),
                        downloadState = DownloadState.DOWNLOADED,
                        thumbnailPath = null,
                        thumbnailRemoteUniqueId = media.item.thumbnailRemoteUniqueId,
                        thumbnailRemoteFileId = media.item.thumbnailRemoteFileId,
                        thumbnailFileId = 0,
                        thumbnailWidth = 0,
                        thumbnailHeight = 0,
                        thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
                        isLocked = false,
                        trashedAt = 0L,
                        isLocalCopy = true,
                        smartLabels = emptyList(),
                        smartText = "",
                        smartIndexedAt = 0L,
                        smartStatus = "PENDING",
                        smartAttempts = 0,
                        smartNextAttemptAt = 0L,
                        smartError = "",
                    )
                }
                require(restoredItems.map { it.id }.distinct().size == restoredItems.size)
                require(restoredItems.map { it.messageId }.distinct().size == restoredItems.size) {
                    "Restored local message IDs collided."
                }
                val customAlbums = portable.albums.filter { it.id.startsWith("custom:") }.map { album ->
                    val mapped = album.itemIds.map {
                        restoredIds[it] ?: throw IllegalArgumentException("Unknown album member.")
                    }
                    album.copy(itemIds = mapped)
                }

                val archiveDirectory = File(
                    context.filesDir,
                    "portable-library/media/${portable.archiveId}",
                ).apply { mkdirs() }
                require(archiveDirectory.isDirectory) { "The restored-file directory could not be created." }
                val previousAlbums = customAlbumStore.albums()
                val createdFiles = mutableListOf<File>()
                var albumRestoreAttempted = false
                try {
                    portable.items.forEachIndexed { index, media ->
                        val target = File(archiveDirectory, File(restoredItems[index].localPath!!).name)
                        if (target.exists()) {
                            require(target.length() == media.bytes.size.toLong() &&
                                PortableArchiveCodec.sha256(target) == media.sha256) {
                                "An existing restored file failed verification."
                            }
                        } else {
                            // Register the target before writing so a partial write is cleaned up.
                            createdFiles += target
                            FileOutputStream(target).use { it.write(media.bytes) }
                        }
                    }
                    albumRestoreAttempted = true
                    customAlbumStore.restoreAlbums(customAlbums)
                    // Room commits all rows or none; restore the album snapshot if it fails.
                    repository.importPortableItems(restoredItems)
                } catch (error: Exception) {
                    if (albumRestoreAttempted) {
                        try {
                            customAlbumStore.restoreSnapshot(previousAlbums)
                        } catch (rollbackError: Exception) {
                            error.addSuppressed(rollbackError)
                        }
                    }
                    createdFiles.forEach { it.delete() }
                    if (archiveDirectory.list()?.isEmpty() == true) archiveDirectory.delete()
                    throw error
                }
                PortableRestoreResult(restoredItems.size, customAlbums.size)
            } finally {
                downloaded.delete()
            }
        }

    suspend fun storageInsights(): StorageInsights = withContext(Dispatchers.IO) {
        val items = repository.itemsForStorage()
        val paths = items.flatMap { listOfNotNull(it.localPath, it.thumbnailPath) }.distinct()
        val sizes = paths.associateWith { path ->
            File(path).let { file -> if (file.isFile) file.length() else 0L }
        }
        buildStorageInsights(items, sizes, cacheLimitBytes())
    }

    suspend fun setCacheLimitBytes(limit: Long) = withContext(Dispatchers.IO) {
        require(limit >= 0L) { "Cache limit cannot be negative." }
        check(preferences.edit().putLong(KEY_CACHE_LIMIT, limit).commit()) {
            "The cache limit could not be saved."
        }
    }

    suspend fun cacheLimitBytes(): Long = withContext(Dispatchers.IO) {
        preferences.getLong(KEY_CACHE_LIMIT, 0L)
    }

    /** Deletes only still-eligible TDLib cache files, oldest first, and never edited/restored files. */
    suspend fun enforceCacheLimit(): CacheCleanupResult = withContext(Dispatchers.IO) {
        val limit = cacheLimitBytes()
        val items = repository.itemsForStorage()
        val paths = items.flatMap { listOfNotNull(it.localPath, it.thumbnailPath) }.distinct()
        val sizes = paths.associateWith { path -> File(path).let { if (it.isFile) it.length() else 0L } }
        val currentBytes = sizes.values.sum()
        if (limit == 0L) return@withContext CacheCleanupResult(0, 0L, currentBytes, false)
        fun isProtectedItem(item: MediaItem): Boolean =
            item.isLocalCopy || item.id.startsWith("local:") || item.id.startsWith("portable:")
        val protectedPaths = items.filter(::isProtectedItem)
            .flatMap { listOfNotNull(it.localPath, it.thumbnailPath) }.toSet()
        val protectedCanonicalPaths = protectedPaths.mapNotNull {
            runCatching { File(it).canonicalPath }.getOrNull()
        }.toSet()
        val candidates = items.filterNot(::isProtectedItem).sortedBy { it.takenAt }.flatMap { item ->
            buildList {
                item.localPath?.let {
                    add(
                        CacheCleanupCandidate(
                            path = it,
                            remoteFileId = item.remoteFileId,
                            expectedSize = item.byteCount,
                            remoteUniqueId = item.remoteUniqueId,
                            chatId = item.chatId,
                            messageId = item.messageId,
                            tdlibFileId = item.tdlibFileId,
                        ),
                    )
                }
                item.thumbnailPath?.let {
                    add(
                        CacheCleanupCandidate(
                            path = it,
                            remoteFileId = item.thumbnailRemoteFileId,
                            expectedSize = 0L,
                            remoteUniqueId = item.thumbnailRemoteUniqueId,
                            chatId = item.chatId,
                            messageId = item.messageId,
                            tdlibFileId = item.thumbnailFileId,
                        ),
                    )
                }
            }
        }
        val directory = File(context.filesDir, "tdlib-files")
        val plan = planCacheCleanup(candidates, currentBytes, limit, directory)
        var deletedFiles = 0
        var deletedBytes = 0L
        for (path in plan.paths) {
            val file = File(path).canonicalFile
            if (path in protectedPaths || file.canonicalPath in protectedCanonicalPaths) continue
            // A path may be shared by aliases or by more than one row. Require every candidate
            // for that canonical file to agree and remain eligible; never let one valid row
            // authorize deletion on behalf of a conflicting or incomplete row.
            val pathCandidates = candidates.filter { candidate ->
                runCatching { File(candidate.path).canonicalFile == file }.getOrDefault(false)
            }
            val pathItems = items.filterNot(::isProtectedItem).filter { item ->
                listOfNotNull(item.localPath, item.thumbnailPath).any { candidatePath ->
                    runCatching { File(candidatePath).canonicalFile == file }.getOrDefault(false)
                }
            }
            fun eligibleNow(): Boolean = pathCandidates.isNotEmpty() && pathCandidates.all {
                com.mygallery.core.domain.isVerifiedCloudBackedCacheFile(it, path, directory) &&
                    com.mygallery.core.domain.isVerifiedCloudBackedCacheFile(
                        it,
                        file.absolutePath,
                        directory,
                    )
            }
            if (pathItems.isEmpty() || !eligibleNow()) continue
            // Stop owned native work and hold the controller's cleanup section through deletion
            // and Room clearing. Recheck eligibility after waiting for an in-flight download.
            val deletedSize = tdlibController.withCacheCleanup(pathItems) {
                if (!eligibleNow()) null else {
                    val size = file.length()
                    if (!file.isFile || size <= 0L || !file.delete()) {
                        throw IllegalStateException("A cache file could not be deleted safely.")
                    }
                    pathItems.flatMap { listOfNotNull(it.localPath, it.thumbnailPath) }
                        .filter { candidatePath ->
                            runCatching { File(candidatePath).canonicalFile == file }.getOrDefault(false)
                        }
                        .distinct()
                        .forEach { repository.clearCacheFile(it) }
                    size
                }
            }
            if (deletedSize != null) {
                deletedFiles++
                deletedBytes += deletedSize
            }
        }
        val remaining = (currentBytes - deletedBytes).coerceAtLeast(0L)
        CacheCleanupResult(deletedFiles, deletedBytes, remaining, remaining > limit)
    }

    private suspend fun readSourceBytes(item: MediaItem, remaining: Long): ByteArray {
        val local = item.localPath?.let { File(it) }?.takeIf {
            it.isFile && it.length() > 0L &&
                (item.byteCount == 0L || it.length() == item.byteCount)
        }
        val file = local ?: run {
            val path = tdlibController.downloadOriginal(item)
                ?: throw IllegalStateException("${item.fileName.ifBlank { item.id }} is unavailable; download it first.")
            File(path)
        }
        require(file.isFile && file.length() > 0L && file.length() <= remaining) {
            "A source photo is missing or exceeds the archive limit."
        }
        val bytes = file.readBytes()
        require(bytes.size.toLong() <= remaining) { "A source photo changed while being read." }
        return bytes
    }

    private fun verifyImageDecodable(bytes: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "An image has invalid dimensions." }
        var sampleSize = 1
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while (sampleSize <= 1_024 && largest / sampleSize > 512) sampleSize *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: throw IllegalArgumentException("An image could not be decoded.")
        if (!bitmap.isRecycled) bitmap.recycle()
        return bounds.outWidth to bounds.outHeight
    }

    private fun imageExtension(bytes: ByteArray, mimeType: String): String {
        val fromMime = mimeType.substringAfterLast('/').lowercase()
        return when {
            bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() -> "jpg"
            bytes.size >= 8 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() -> "png"
            bytes.size >= 6 && bytes[0] == 'G'.code.toByte() -> "gif"
            bytes.size >= 12 && bytes[0] == 'R'.code.toByte() -> "webp"
            bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte() -> "bmp"
            fromMime in setOf("png", "gif", "webp", "heic", "heif", "bmp") -> fromMime
            else -> "jpg"
        }
    }

    private fun negativeMessageId(value: String): Long {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        var raw = 0L
        for (index in 0 until 8) raw = (raw shl 8) or (digest[index].toLong() and 0xff)
        return -(raw and Long.MAX_VALUE).coerceAtLeast(1L)
    }

    private companion object {
        const val KEY_CACHE_LIMIT = "cache_limit_bytes"
    }
}
