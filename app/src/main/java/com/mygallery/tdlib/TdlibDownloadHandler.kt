package com.mygallery.tdlib

import android.graphics.BitmapFactory
import android.util.Log
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.tdlib.isExpectedRemoteFile
import com.mygallery.core.tdlib.isExpectedRemoteUniqueFile
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isLegacyNumericRemoteUniqueIdentity
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity
import com.mygallery.core.tdlib.isValidRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.core.tdlib.isVerifiedRemoteIdRotation
import com.mygallery.core.tdlib.isVerifiedRemoteIdRotationForNativeFile
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.tdlib.fullDownloadPriority
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.TdlibFileRange
import com.mygallery.core.tdlib.normalizedDownloadProgress
import com.mygallery.core.tdlib.offscreenFileIds
import com.mygallery.core.tdlib.resolveTdlibFileRange
import com.mygallery.core.tdlib.thumbnailDownloadPriority
import com.mygallery.core.tdlib.validateFileIdentityMatches
import com.mygallery.core.tdlib.visibleFileIds as visibleDownloadFileIds
import com.mygallery.core.tdlib.withoutAmbiguousFileIds
import com.mygallery.data.local.MediaDownloadUpdate
import com.mygallery.data.local.MediaItemEntity
import com.mygallery.data.local.toMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.drinkless.tdlib.JsonClient
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Internal visible-window downloads, identity resolution, and cancellation ownership. */

private const val GALLERY_DOWNLOAD_LOG_TAG = "GalleryDownload"

internal data class TdlibRangeRequest(val offset: Long, val limit: Long) {
    init {
        require(offset >= 0L && limit > 0L) { "Invalid TDLib download range." }
    }
}

internal typealias TdlibRangeCallback = (TdlibFileRange) -> Unit

/**
 * Build a safe log message without TDLib exception messages or stack contents. Links,
 * credentials, and file identifiers must not be written to the gallery download log.
 */
internal fun galleryDownloadFailureMessage(error: Throwable): String {
    val exceptionName = error.javaClass.simpleName.ifEmpty { "error" }
    val category = when (error) {
        is LinkageError -> "native-linkage:$exceptionName"
        is TdlibRequestException -> "tdlib-request:${error.code}"
        else -> "download-refresh:$exceptionName"
    }
    val fallbackLocation = Throwable().stackTrace
    val location = error.stackTrace.firstOrNull()
        ?: fallbackLocation.getOrNull(2)
        ?: fallbackLocation.getOrNull(1)
    val functionName = location?.methodName ?: "unknown"
    val lineNumber = location?.lineNumber ?: -1
    return "Caught $category at $functionName:$lineNumber; cached gallery data was retained."
}

private fun logGalleryDownloadFailure(error: Throwable) {
    Log.w(GALLERY_DOWNLOAD_LOG_TAG, galleryDownloadFailureMessage(error))
}

/** UI progress is observational and must never change the download result. */
private fun reportDownloadProgress(callback: ((Float) -> Unit)?, progress: Float) {
    if (callback == null) return
    try {
        callback(progress.coerceIn(0f, 1f))
    } catch (_: Exception) {
        // A failed UI callback must not fail or cancel the native download.
    }
}

private fun saturatedAdd(left: Long, right: Long): Long =
    if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

/** The v1 numeric value is not proof of a RemoteFile.unique_id or a download target. */
private fun isUnverifiedLegacyNumericIdentity(
    nativeFileId: Int,
    remoteUniqueId: String,
    remoteFileId: String,
): Boolean = remoteFileId.isEmpty() &&
    isLegacyNumericRemoteUniqueIdentity(nativeFileId, remoteUniqueId)

internal suspend fun AndroidTdlibController.downloadOriginalImpl(fileId: Int): String? {
    if (fileId == 0) return null
    val generation = directDownloadGeneration.get()
    return directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        val items = mediaDao.itemsByFileId(fileId)
        val item = when (items.size) {
            0 -> return@withLock null
            1 -> items.single()
            else -> throw IllegalStateException("The numeric file ID is ambiguous.")
        }
        downloadOriginalResolved(item.toMediaItem())
    }
}

internal suspend fun AndroidTdlibController.downloadOriginalImpl(item: MediaItem): String? {
    val generation = directDownloadGeneration.get()
    return directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        downloadOriginalResolved(item)
    }
}

/** The caller holds [directDownloadMutex] across the complete refresh/download operation. */

internal suspend fun AndroidTdlibController.downloadOriginalWithProgressImpl(
    item: MediaItem,
    onProgress: (Float) -> Unit,
): String? {
    reportDownloadProgress(onProgress, 0f)
    // A complete original must not race a player-owned sparse range for the same native ID.
    // Cancel player work first, then wait for native ownership to become quiescent before
    // acquiring the direct-download lock for the full request.
    if (item.kind == MediaKind.VIDEO) {
        cancelPlayerDownloadImpl(item)
        cancelDownloadForItemImpl(item)
    }
    val generation = directDownloadGeneration.get()
    return directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        downloadOriginalResolved(item, onProgress)
    }
}

internal suspend fun AndroidTdlibController.downloadOriginalRangeImpl(
    item: MediaItem,
    offset: Long,
    limit: Long,
    onProgress: (Float) -> Unit,
): TdlibFileRange? {
    val range = TdlibRangeRequest(offset, limit)
    reportDownloadProgress(onProgress, 0f)
    var resolvedRange: TdlibFileRange? = null
    val generation = directDownloadGeneration.get()
    directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        downloadOriginalResolved(
            item = item,
            // The callback also marks this as player-owned work so cancellation cannot
            // accidentally cancel a visible-grid request for the same media row.
            onProgress = onProgress,
            range = range,
            onRange = { resolvedRange = it },
        )
    }
    return resolvedRange?.takeIf {
        item.byteCount <= 0L || it.fileSize <= 0L || it.fileSize == item.byteCount
    }
}

internal suspend fun AndroidTdlibController.downloadOriginalResolved(
    item: MediaItem,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    if (cacheCleanupMediaIds.containsKey(item.id)) {
        throw CancellationException("This media row is being cache-cleaned.")
    }
    if (isUnverifiedLegacyNumericIdentity(
            item.tdlibFileId,
            item.remoteUniqueId,
            item.remoteFileId,
        )
    ) return null
    val portable = item.id.startsWith("portable:")
    if (portable) return downloadPortableOriginalResolved(item, onProgress, range, onRange)
    // Edited and other local rows own their files and are never refreshed through a channel.
    if (item.isLocalCopy || item.id.startsWith("local:")) return null
    val hasChannelIdentity = item.chatId != 0L || item.messageId != 0L
    if (hasChannelIdentity &&
        (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId))
    ) return null
    val expectedRemoteFileId = item.remoteFileId.takeIf { it.isNotEmpty() }?.also {
        require(isValidRemoteId(it)) { "The cached remote file ID is malformed." }
    }
    val expectedRemoteUniqueId = item.remoteUniqueId.takeIf { it.isNotEmpty() }?.also {
        require(isValidRemoteUniqueId(it)) { "The cached remote unique ID is malformed." }
    }
    if (!hasChannelIdentity) {
        return if (expectedRemoteFileId != null) {
            downloadOriginalByRemoteIdResolved(
                remoteFileId = expectedRemoteFileId,
                expectedRemoteUniqueId = expectedRemoteUniqueId,
                expectedItemId = item.id,
                onProgress = onProgress,
                range = range,
                onRange = onRange,
            )
        } else {
            downloadLegacyUniqueOriginalResolved(item, onProgress, range, onRange)
        }
    }
    return downloadMessageOriginal(
        item,
        expectedRemoteFileId = expectedRemoteFileId,
        expectedRemoteUniqueId = expectedRemoteUniqueId,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

internal suspend fun AndroidTdlibController.downloadOriginalByRemoteIdImpl(remoteFileId: String): String? {
    val generation = directDownloadGeneration.get()
    return directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        downloadOriginalByRemoteIdResolved(remoteFileId)
    }
}

internal suspend fun AndroidTdlibController.downloadOriginalByRemoteIdResolved(
    remoteFileId: String,
    expectedRemoteUniqueId: String? = null,
    expectedItemId: String? = null,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    require(isDownloadableRemoteId(remoteFileId)) {
        "A non-URL TDLib remote.id is required for this download."
    }
    if (expectedRemoteUniqueId != null) require(isValidRemoteUniqueId(expectedRemoteUniqueId)) {
        "A valid remote unique ID is required."
    }
    val items = mediaDao.itemsByRemoteFileId(remoteFileId)
    val item = when {
        expectedItemId != null -> mediaDao.itemById(expectedItemId)
            ?: throw IllegalStateException("The expected gallery row is missing.")
        items.size == 0 -> return null
        items.size == 1 -> items.single()
        else -> throw IllegalStateException("The remote file ID is ambiguous.")
    }
    if (items.size > 1 && expectedItemId == null ||
        expectedItemId != null && items.any { it.id != item.id }
    ) {
        throw IllegalStateException("The remote file ID is ambiguous.")
    }
    if (cacheCleanupMediaIds.containsKey(item.id)) {
        throw CancellationException("This media row is being cache-cleaned.")
    }
    if (item.isLocalCopy || item.id.startsWith("local:") || item.id.startsWith("portable:")) {
        return null
    }
    if (isUnverifiedLegacyNumericIdentity(
            item.tdlibFileId,
            item.remoteUniqueId,
            item.remoteFileId,
        )
    ) return null
    if ((item.chatId != 0L || item.messageId != 0L) &&
        (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId))
    ) return null
    val uniqueId = expectedRemoteUniqueId ?: item.remoteUniqueId.takeIf { it.isNotEmpty() }
    if (uniqueId == null) return null
    if (expectedItemId != null) {
        require(item.remoteUniqueId == uniqueId) {
            "The expected gallery row has a different remote unique ID."
        }
        if (item.remoteFileId.isNotEmpty() && item.remoteFileId != remoteFileId) {
            // The resolver must still return the same stable unique_id for this exact channel
            // row. No-channel and portable rows retain the exact remote.id requirement.
            require(
                item.chatId != 0L && isPersistentTdlibMessageId(item.messageId) &&
                    isValidRemoteUniqueId(item.remoteUniqueId),
            ) { "The expected gallery row has a different remote file ID." }
        }
    }
    if (item.chatId != 0L && item.messageId != 0L && expectedItemId == null) {
        return downloadMessageOriginal(
            item.toMediaItem(),
            expectedRemoteFileId = remoteFileId,
            expectedRemoteUniqueId = uniqueId,
            onProgress = onProgress,
            range = range,
            onRange = onRange,
        )
    }
    return downloadRemoteFileResolved(
        remoteFileId = remoteFileId,
        expectedRemoteUniqueId = uniqueId,
        expectedItemId = item.id,
        // Channel rows use downloadMessageOriginal above. This direct path is for
        // legacy/no-channel rows and must not apply an ambiguous gallery update.
        updateGallery = false,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

/** Resolves an old unique-only row only through an unambiguous synced channel identity. */

internal suspend fun AndroidTdlibController.downloadLegacyUniqueOriginalResolved(
    item: MediaItem,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    val remoteUniqueId = item.remoteUniqueId
    if (!isValidRemoteUniqueId(remoteUniqueId)) return null
    val remoteFileId = syncedRemoteFileId(remoteUniqueId) ?: return null
    return downloadRemoteFileResolved(
        remoteFileId = remoteFileId,
        expectedRemoteUniqueId = remoteUniqueId,
        expectedItemId = item.id,
        // The synced source and this legacy row can share unique_id. Return the verified
        // bytes without applying an ambiguous gallery-row update; sync owns any later
        // durable backfill when a persistent channel message is available.
        updateGallery = false,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

/** Portable rows keep their bytes local; only a missing-byte request uses a remote source. */

internal suspend fun AndroidTdlibController.downloadPortableOriginalResolved(
    item: MediaItem,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    val remoteUniqueId = item.remoteUniqueId.takeIf { it.isNotEmpty() }?.also {
        require(isValidRemoteUniqueId(it)) { "The portable remote unique ID is malformed." }
    }
    val archivedRemoteFileId = item.remoteFileId.takeIf { it.isNotEmpty() }?.also {
        require(isValidRemoteId(it)) { "The portable remote file ID is malformed." }
    }
    // A portable row has no channel message to refresh. Require the authenticated stable
    // identity even when a v2 manifest happens to contain only remote.id.
    if (remoteUniqueId == null) return null
    val remoteFileId = archivedRemoteFileId
        ?: syncedRemoteFileId(remoteUniqueId)
        ?: return null
    return downloadRemoteFileResolved(
        remoteFileId = remoteFileId,
        expectedRemoteUniqueId = remoteUniqueId,
        expectedItemId = item.id,
        updateGallery = false,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

/**
 * Returns one verified remote.id, never an arbitrary row when several remotes share a key.
 * A migrated channel row may still have a blank remote.id; refresh that exact channel message
 * so the old unique-only archive can be resolved without guessing from the native file ID.
 */

internal suspend fun AndroidTdlibController.syncedRemoteFileId(remoteUniqueId: String): String? {
    if (!isValidRemoteUniqueId(remoteUniqueId)) return null
    val candidates = mediaDao.itemsByRemoteUniqueId(remoteUniqueId).filter { candidate ->
        !candidate.isLocalCopy && !candidate.id.startsWith("local:") &&
            !candidate.id.startsWith("portable:") && candidate.chatId != 0L &&
            isPersistentTdlibMessageId(candidate.messageId)
    }
    // A malformed synced identity is not a reason to ignore a possible conflict. Blank IDs
    // are simply not backfill evidence; every nonblank value must be valid and agree.
    candidates.forEach { candidate ->
        require(candidate.remoteFileId.isEmpty() || isValidRemoteId(candidate.remoteFileId)) {
            "The synced channel row has a malformed remote file ID."
        }
    }
    require(candidates.size <= 1) { "The synced remote unique ID is ambiguous." }
    val candidate = candidates.singleOrNull() ?: return null
    if (candidate.remoteFileId.isNotEmpty()) {
        require(
            isPersistentRemoteFileIdentity(
                candidate.tdlibFileId,
                candidate.remoteFileId,
                candidate.remoteUniqueId,
            ),
        ) { "The synced channel row has an incomplete remote identity." }
        return candidate.remoteFileId
    }

    val id = requireClient()
    // A migrated numeric value is only a matching hint. Refresh the exact channel message and
    // require the response to confirm that same unique_id before using its remote.id.
    val refreshed = refreshMessageForDownload(
        id = id,
        chatId = candidate.chatId,
        messageId = candidate.messageId,
        expectedRemoteUniqueId = remoteUniqueId,
    )
    return refreshed.remoteFileId.takeIf { isValidRemoteId(it) }
}

internal suspend fun AndroidTdlibController.downloadRemoteFileResolved(
    remoteFileId: String,
    expectedRemoteUniqueId: String?,
    expectedItemId: String?,
    updateGallery: Boolean,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    require(isDownloadableRemoteId(remoteFileId)) {
        "A non-URL TDLib remote.id is required for this download."
    }
    val id = requireClient()
    val expectedItem = if (expectedItemId != null) {
        mediaDao.itemById(expectedItemId)
            ?: throw IllegalStateException("The expected gallery row is missing.")
    } else {
        null
    }
    val file = request(
        id,
        JSONObject()
            .put("@type", "getRemoteFile")
            .put("remote_file_id", remoteFileId)
            .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
    )
    val remote = file.optJSONObject("remote")
    val actualRemoteFileId = remote?.optString("id", "").orEmpty()
    val actualRemoteUniqueId = remote?.optString("unique_id", "").orEmpty()
    val exactExpectedRow = expectedItem != null && expectedItem.id == expectedItemId &&
        expectedItem.chatId != 0L && isPersistentTdlibMessageId(expectedItem.messageId) &&
        isValidRemoteUniqueId(expectedItem.remoteUniqueId) &&
        (expectedRemoteUniqueId == null || expectedItem.remoteUniqueId == expectedRemoteUniqueId)
    val rotated = isVerifiedRemoteIdRotation(
        expectedItem?.remoteFileId.orEmpty(),
        expectedItem?.remoteUniqueId.orEmpty(),
        actualRemoteFileId,
        actualRemoteUniqueId,
        exactExpectedRow,
    )
    require((isExpectedRemoteFile(actualRemoteFileId, remoteFileId) || rotated) &&
        (expectedItem == null || expectedItem.remoteFileId.isEmpty() ||
            expectedItem.remoteFileId == actualRemoteFileId || rotated) &&
        (expectedRemoteUniqueId == null ||
            isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedRemoteUniqueId)) &&
        (expectedItem == null ||
            isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedItem.remoteUniqueId))
    ) { "TDLib resolved a different remote file identity." }
    require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
        "TDLib returned a file without a remote unique ID."
    }
    val resolvedFileId = file.optInt("id", 0)
    if (rotated) {
        // A new resolver or native ID must not silently belong to another gallery row. The
        // exact expected row is allowed to own the old identity, never a conflicting one.
        fun requireSingleOwner(matches: List<MediaItemEntity>, description: String) {
            require(matches.all { it.id == expectedItemId }) {
                "The rotated $description identity is ambiguous."
            }
        }
        requireSingleOwner(
            mediaDao.itemsByRemoteFileId(actualRemoteFileId) +
                mediaDao.itemsByThumbnailRemoteFileId(actualRemoteFileId),
            "remote file",
        )
        requireSingleOwner(
            mediaDao.itemsByRemoteUniqueId(actualRemoteUniqueId) +
                mediaDao.itemsByThumbnailRemoteUniqueId(actualRemoteUniqueId),
            "persistent unique",
        )
        if (resolvedFileId > 0) {
            requireSingleOwner(
                mediaDao.itemsByFileId(resolvedFileId) +
                    mediaDao.itemsByThumbnailFileId(resolvedFileId),
                "numeric file",
            )
        }
    }
    return downloadFileById(
        id = id,
        fileId = resolvedFileId,
        updateGallery = updateGallery,
        expectedRemoteFileId = if (rotated) actualRemoteFileId else remoteFileId,
        expectedRemoteUniqueId = actualRemoteUniqueId,
        expectedItemId = expectedItemId,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

internal fun AndroidTdlibController.cancelPlayerDownloadImpl(item: MediaItem) {
    // Player cancellation must not wait for directDownloadMutex: that mutex is held by the
    // very request which is being cancelled. Register the cancellation marker synchronously;
    // native cancellation finishes on the controller scope and the player coroutine is
    // cancelled by its caller immediately afterwards.
    if (closeRequested.get() || logoutInProgress.get() || initializing.get()) {
        throw CancellationException("TDLib is closing or replacing its client.")
    }
    if (clientId == null) return
    val requestIds = synchronized(downloadStateLock) {
        activeDownloadMedia.entries
            .filter { (requestId, mediaId) ->
                mediaId == item.id && downloadProgressCallbacks.containsKey(requestId)
            }
            .map { it.key }
            .toSet()
    }
    requestIds.forEach { requestId ->
        val fileId = activeDownloadFileIds[requestId] ?: return@forEach
        if (activeDownloadRequests[fileId] != requestId) return@forEach
        if (!downloadCancellations.containsKey(requestId)) {
            cancelDownloadAndForget(fileId, requestId)
        }
    }
}

internal suspend fun AndroidTdlibController.cancelDownloadForItemImpl(item: MediaItem) {
    // A direct item/archive operation holds this mutex from its first refresh through the
    // final native download. Waiting here prevents cache cleanup from missing that window.
    withDirectDownloadLock { cancelDownloadForItemLocked(item) }
}

internal suspend fun <T> AndroidTdlibController.withCacheCleanupImpl(items: List<MediaItem>, block: suspend () -> T): T {
    require(items.isNotEmpty()) { "Cache cleanup requires at least one stable media row." }
    val mediaIds = items.map { it.id }.toSet()
    return withDirectDownloadLock {
        // Invalidate operations which were queued behind this cleanup before allowing any
        // later direct operation to proceed.
        directDownloadGeneration.incrementAndGet()
        synchronized(downloadStateLock) {
            mediaIds.forEach { cacheCleanupMediaIds[it] = true }
        }
        try {
            items.forEach { cancelDownloadForItemLocked(it) }
            // Keep the direct-download lock and requeue suppression through both file deletion
            // and the corresponding Room update. A late worker snapshot cannot requeue here.
            block()
        } finally {
            synchronized(downloadStateLock) {
                mediaIds.forEach { cacheCleanupMediaIds.remove(it) }
            }
        }
    }
}

internal fun AndroidTdlibController.requireDirectDownloadGeneration(generation: Long) {
    if (directDownloadGeneration.get() != generation) {
        throw CancellationException("A cache cleanup invalidated this download; retry from a fresh snapshot.")
    }
}

/** Bounded lock acquisition; the cleanup callback itself is never interrupted by a timeout. */

internal suspend fun <T> AndroidTdlibController.withDirectDownloadLock(block: suspend () -> T): T {
    val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(DOWNLOAD_LOCK_TIMEOUT_MS)
    val startedAt = System.nanoTime()
    while (!directDownloadMutex.tryLock()) {
        if (System.nanoTime() - startedAt >= timeoutNanos) {
            throw IllegalStateException("A direct download did not become quiescent; cache cleanup was aborted.")
        }
        delay(50L)
    }
    try {
        return block()
    } finally {
        directDownloadMutex.unlock()
    }
}

internal suspend fun AndroidTdlibController.cancelDownloadForItemLocked(item: MediaItem) {
    if (closeRequested.get() || logoutInProgress.get() || initializing.get()) {
        throw CancellationException("TDLib is closing or replacing its client; cache cleanup was aborted.")
    }
    val id = clientId
    if (id == null) {
        if (activeDownloadMedia.entries.any { it.value == item.id } ||
            downloadCancellations.size > 0
        ) {
            throw CancellationException("The TDLib client generation changed; cache cleanup was aborted.")
        }
        return
    }
    var rounds = 0
    while (true) {
        val requestIds = activeDownloadMedia.entries
            .filter { it.value == item.id }
            .map { it.key }
            .toSet()
        if (requestIds.isEmpty()) return
        rounds++
        if (rounds > MAX_DOWNLOAD_CANCELLATION_ROUNDS) {
            throw IllegalStateException("Downloads did not become quiescent; cache cleanup was aborted.")
        }
        requestIds.forEach { requestId ->
            // Use the tracked cancellation path even when this caller initiated it. The marker
            // keeps worker finally blocks from discarding ownership before native cancellation.
            val existingCancellation = downloadCancellations[requestId]
            if (existingCancellation != null) {
                existingCancellation.await()
            } else {
                val fileId = activeDownloadFileIds[requestId]
                if (fileId != null && activeDownloadRequests[fileId] == requestId) {
                    cancelDownloadAndForget(fileId, requestId)
                    downloadCancellations[requestId]?.await()
                }
            }
            if (clientId != id || closeRequested.get() || logoutInProgress.get() || initializing.get()) {
                throw CancellationException("The TDLib client generation changed during cancellation.")
            }
            val fileId = activeDownloadFileIds[requestId]
            if (fileId == null) {
                if (activeDownloadMedia.containsKey(requestId)) {
                    throw IllegalStateException("The download ownership handle is incomplete.")
                }
                return@forEach
            }
            val owner = activeDownloadRequests[fileId]
            if (owner != null && owner != requestId) {
                throw IllegalStateException("A newer download owns the native file ID; cache cleanup was aborted.")
            }
            if (owner == requestId) {
                // Native cancellation was not confirmed. Leave the marker in place and retry
                // in the next bounded round rather than authorizing cache deletion.
                return@forEach
            }
            if (!finishDownloadCancellation(fileId, requestId)) {
                throw IllegalStateException("A newer download owns the native file ID; cache cleanup was aborted.")
            }
        }
    }
}

internal suspend fun AndroidTdlibController.downloadMessageOriginal(
    item: MediaItem,
    expectedRemoteFileId: String? = null,
    expectedRemoteUniqueId: String? = null,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    val id = requireClient()
    val refreshed = refreshMessageForDownload(
        id = id,
        chatId = item.chatId,
        messageId = item.messageId,
        expectedRemoteFileId = expectedRemoteFileId,
        expectedRemoteUniqueId = expectedRemoteUniqueId,
    )
    val fileId = refreshed.tdlibFileId
    val remoteFileId = refreshed.remoteFileId
    val remoteUniqueId = refreshed.remoteUniqueId
    require(isDownloadableRemoteId(remoteFileId)) {
        "TDLib returned a URL-only file; download generation is not supported."
    }
    require(isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId)) {
        "TDLib did not provide a downloadable persistent file identity."
    }
    return downloadFileById(
        id = id,
        fileId = fileId,
        updateGallery = true,
        expectedRemoteFileId = remoteFileId,
        expectedRemoteUniqueId = remoteUniqueId,
        expectedItemId = refreshed.id,
        onProgress = onProgress,
        range = range,
        onRange = onRange,
    )
}

/** Refreshes both file variants before any channel download, including after process death. */

internal suspend fun AndroidTdlibController.refreshMessageForDownload(
    id: Int,
    chatId: Long,
    messageId: Long,
    expectedRemoteFileId: String? = null,
    expectedRemoteUniqueId: String? = null,
    expectedThumbnailRemoteFileId: String? = null,
    expectedThumbnailRemoteUniqueId: String? = null,
): MediaItemEntity {
    require(chatId != 0L && isPersistentTdlibMessageId(messageId)) {
        "A persistent channel message identity is required."
    }
    // Capture the cached generation before network I/O. refreshMessage checks this snapshot
    // again in its transaction, so two overlapping refreshes cannot overwrite one another.
    val expectedRow = mediaDao.findMessage(chatId, messageId)
    if (expectedRow?.let {
        it.isLocalCopy || it.id.startsWith("local:") || it.id.startsWith("portable:")
    } == true
    ) {
        throw IllegalStateException("A local or portable row cannot be refreshed.")
    }
    val message = request(
        id,
        JSONObject()
            .put("@type", "getMessage")
            .put("chat_id", chatId)
            .put("message_id", messageId),
    )
    requireClientGeneration(id)
    if (message.optLong("chat_id", 0L) != chatId || message.optLong("id", 0L) != messageId) {
        throw IllegalStateException("TDLib returned a different channel message.")
    }
    val mapped = TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId)
        ?: throw IllegalStateException("The channel message is no longer a downloadable photo.")
    require(hasResolvableGalleryIdentity(mapped)) {
        "TDLib omitted a resolvable gallery file identity; the cached row was not changed."
    }
    val resolved = resolveGalleryIdentity(id, mapped)
    val exactExpectedRow = expectedRow != null && expectedRow.id == resolved.id &&
        expectedRow.chatId == chatId && expectedRow.messageId == messageId &&
        resolved.chatId == expectedRow.chatId && resolved.messageId == expectedRow.messageId
    fun remoteIdMatches(
        actualRemoteId: String,
        expectedRemoteId: String?,
        cachedRemoteId: String,
        cachedUniqueId: String,
        actualUniqueId: String,
        cachedNativeId: Int,
        actualNativeId: Int,
    ): Boolean {
        if (expectedRemoteId == null || isExpectedRemoteFile(actualRemoteId, expectedRemoteId)) {
            return true
        }
        val nativeIdentityVerified = exactExpectedRow && cachedNativeId > 0 &&
            cachedNativeId == actualNativeId && cachedUniqueId == actualUniqueId
        return (nativeIdentityVerified || expectedRemoteId == cachedRemoteId) &&
            isVerifiedRemoteIdRotation(
                cachedRemoteId,
                cachedUniqueId,
                actualRemoteId,
                actualUniqueId,
                exactExpectedRow,
            )
    }
    // Each variant is checked independently: documents may legitimately have no thumbnail.
    require(
        remoteIdMatches(
            resolved.remoteFileId,
            expectedRemoteFileId,
            expectedRow?.remoteFileId.orEmpty(),
            expectedRow?.remoteUniqueId.orEmpty(),
            resolved.remoteUniqueId,
            expectedRow?.tdlibFileId ?: 0,
            resolved.tdlibFileId,
        ) && (expectedRemoteUniqueId == null ||
            isExpectedRemoteUniqueFile(resolved.remoteUniqueId, expectedRemoteUniqueId)),
    ) { "The photo's remote identity changed without stable row verification." }
    require(
        remoteIdMatches(
            resolved.thumbnailRemoteFileId,
            expectedThumbnailRemoteFileId,
            expectedRow?.thumbnailRemoteFileId.orEmpty(),
            expectedRow?.thumbnailRemoteUniqueId.orEmpty(),
            resolved.thumbnailRemoteUniqueId,
            expectedRow?.thumbnailFileId ?: 0,
            resolved.thumbnailFileId,
        ) && (expectedThumbnailRemoteUniqueId == null ||
            isExpectedRemoteUniqueFile(
                resolved.thumbnailRemoteUniqueId,
                expectedThumbnailRemoteUniqueId,
            )),
    ) { "The photo's thumbnail identity changed without stable row verification." }
    require(hasCompleteGalleryIdentity(resolved)) {
        "TDLib did not provide a complete gallery file identity; the cached row was not changed."
    }
    if (resolved.thumbnailFileId != 0 || resolved.thumbnailRemoteFileId.isNotBlank() ||
        resolved.thumbnailRemoteUniqueId.isNotBlank() || expectedThumbnailRemoteFileId != null ||
        expectedThumbnailRemoteUniqueId != null
    ) {
        require(resolved.thumbnailFileId > 0) {
            "TDLib did not resolve the requested thumbnail identity; the cached row was not changed."
        }
    }
    // The strict merge clears stale paths and identities when TDLib omits either variant.
    // Callers require a complete identity immediately before issuing downloadFile.
    requireClientGeneration(id)
    val refreshed = mediaDao.refreshMessage(
        chatId = chatId,
        messageId = messageId,
        item = resolved,
        preserveMissingIdentity = false,
        expectedRowMissing = expectedRow == null,
        expectedRowItemId = expectedRow?.id,
        expectedRowFullFileId = expectedRow?.tdlibFileId,
        expectedRowFullRemoteUniqueId = expectedRow?.remoteUniqueId,
        expectedRowThumbnailFileId = expectedRow?.thumbnailFileId,
        expectedRowThumbnailRemoteUniqueId = expectedRow?.thumbnailRemoteUniqueId,
        expectedRowFullRemoteFileId = expectedRow?.remoteFileId,
        expectedRowThumbnailRemoteFileId = expectedRow?.thumbnailRemoteFileId,
        expectedRowSnapshot = expectedRow,
    )
    requireClientGeneration(id)
    if (mediaDao.reconciliationPass(chatId)?.status == "DIRTY") syncChannel()
    failedDownloads.remove(refreshed.tdlibFileId)
    failedDownloads.remove(refreshed.thumbnailFileId)
    return refreshed
}

/** Resolves all three file identifiers without treating unique_id as a remote.id substitute. */
internal suspend fun AndroidTdlibController.resolveGalleryIdentity(id: Int, item: MediaItemEntity): MediaItemEntity {
    val full = resolveFileIdentity(
        id,
        item.tdlibFileId,
        item.remoteFileId,
        item.remoteUniqueId,
    )
    val thumbnail = resolveFileIdentity(
        id,
        item.thumbnailFileId,
        item.thumbnailRemoteFileId,
        item.thumbnailRemoteUniqueId,
    )
    return item.copy(
        tdlibFileId = full.nativeFileId,
        remoteFileId = full.remoteFileId,
        remoteUniqueId = full.remoteUniqueId,
        thumbnailFileId = thumbnail.nativeFileId,
        thumbnailRemoteFileId = thumbnail.remoteFileId,
        thumbnailRemoteUniqueId = thumbnail.remoteUniqueId,
    )
}

/**
 * getFile can fill missing remote fields when TDLib supplied a native ID. getRemoteFile is
 * used only for a real remote.id; unique_id is never passed to that resolver. Known native and
 * unique IDs must agree. A remote.id may rotate only for the same native file and stable unique_id;
 * blank fields may be filled by the verified response.
 */

internal suspend fun AndroidTdlibController.resolveFileIdentity(
    id: Int,
    nativeFileId: Int,
    remoteFileId: String,
    remoteUniqueId: String,
): ResolvedFileIdentity {
    require(nativeFileId >= 0) { "TDLib returned a negative native file ID." }
    if (remoteFileId.isNotBlank()) require(isValidRemoteId(remoteFileId)) {
        "TDLib returned a malformed remote file ID."
    }
    if (remoteUniqueId.isNotBlank()) require(isValidRemoteUniqueId(remoteUniqueId)) {
        "TDLib returned a malformed remote unique ID."
    }
    if (nativeFileId > 0 && remoteFileId.isNotBlank() && remoteUniqueId.isNotBlank()) {
        return ResolvedFileIdentity(nativeFileId, remoteFileId, remoteUniqueId)
    }
    if (nativeFileId == 0 && !isDownloadableRemoteId(remoteFileId)) {
        // There is no supported resolver for a unique-id-only, URL-only, or unknown file.
        // In particular, do not call getRemoteFile for an HTTP(S) identity that needs
        // file-generation callbacks this app does not implement.
        return ResolvedFileIdentity(nativeFileId, remoteFileId, remoteUniqueId)
    }
    val file = if (nativeFileId > 0) {
        request(
            id,
            JSONObject()
                .put("@type", "getFile")
                .put("file_id", nativeFileId),
        )
    } else {
        request(
            id,
            JSONObject()
                .put("@type", "getRemoteFile")
                .put("remote_file_id", remoteFileId)
                .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
        )
    }
    requireClientGeneration(id)
    val resolvedNativeFileId = file.optInt("id", 0)
    require(resolvedNativeFileId >= 0) { "TDLib returned a negative native file ID." }
    if (nativeFileId > 0) {
        require(resolvedNativeFileId == nativeFileId) {
            "TDLib resolved a different native file ID."
        }
    }
    val remote = file.optJSONObject("remote")
        ?: throw IllegalStateException("TDLib returned a file without remote metadata.")
    val actualRemoteFileId = remote.optString("id", "").orEmpty()
    val actualRemoteUniqueId = remote.optString("unique_id", "").orEmpty()
    if (actualRemoteFileId.isNotEmpty()) require(isValidRemoteId(actualRemoteFileId)) {
        "TDLib returned a malformed remote file ID."
    }
    if (actualRemoteUniqueId.isNotEmpty()) require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
        "TDLib returned a malformed remote unique ID."
    }
    if (remoteFileId.isNotBlank()) {
        val remoteIdMatches = isExpectedRemoteFile(actualRemoteFileId, remoteFileId) ||
            isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = nativeFileId,
                downloadedNativeFileId = resolvedNativeFileId,
                cachedRemoteFileId = remoteFileId,
                cachedRemoteUniqueId = remoteUniqueId,
                observedRemoteFileId = actualRemoteFileId,
                observedRemoteUniqueId = actualRemoteUniqueId,
            )
        require(remoteIdMatches) {
            "TDLib resolved a different remote file ID without stable identity verification."
        }
    }
    if (remoteUniqueId.isNotBlank()) {
        require(isExpectedRemoteUniqueFile(actualRemoteUniqueId, remoteUniqueId)) {
            "TDLib resolved a different remote unique ID."
        }
    }
    return ResolvedFileIdentity(
        nativeFileId = resolvedNativeFileId,
        remoteFileId = actualRemoteFileId,
        remoteUniqueId = actualRemoteUniqueId,
    )
}

/** Maps a sync response and resolves missing native/remote metadata before persistence. */

internal suspend fun AndroidTdlibController.downloadFileById(
    id: Int,
    fileId: Int,
    updateGallery: Boolean,
    expectedRemoteFileId: String? = null,
    expectedRemoteUniqueId: String? = null,
    expectedItemId: String? = null,
    priority: Int = 1,
    expectedRequestId: Long? = null,
    onProgress: ((Float) -> Unit)? = null,
    range: TdlibRangeRequest? = null,
    onRange: TdlibRangeCallback? = null,
): String? {
    if (fileId <= 0) return null
    if (expectedItemId?.let { cacheCleanupMediaIds.containsKey(it) } == true ||
        expectedRequestId != null && cancelRequestedDownloadRequests.containsKey(expectedRequestId)
    ) throw CancellationException("This download is being cache-cleaned or cancelled.")
    require(expectedRemoteFileId != null && isDownloadableRemoteId(expectedRemoteFileId)) {
        "Every download requires a non-URL TDLib remote.id."
    }
    require(expectedRemoteUniqueId != null && isValidRemoteUniqueId(expectedRemoteUniqueId)) {
        "Every download requires a valid remote unique ID."
    }
    require(!updateGallery || expectedItemId != null) {
        "A gallery download requires a stable row identity."
    }
    if (updateGallery) {
        require(
            isPersistentRemoteFileIdentity(
                fileId,
                expectedRemoteFileId.orEmpty(),
                expectedRemoteUniqueId.orEmpty(),
            ),
        ) { "A gallery download requires a complete persistent remote identity." }
    }
    // Every direct download needs an ownership generation, including non-gallery archive
    // requests. Otherwise a reused native file ID can overlap a gallery request. Worker calls
    // supply their existing request ID and do not register a second owner here.
    val ownsRequest = expectedRequestId == null
    val requestId = expectedRequestId ?: if (ownsRequest) {
        downloadRequestIds.incrementAndGet()
    } else {
        null
    }
    if (ownsRequest) {
        val ownedRequestId = requestId ?: error("A download request ID is required.")
        synchronized(downloadStateLock) {
            if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
                throw CancellationException("The TDLib client generation changed.")
            }
            check(activeDownloadRequests[fileId] == null) {
                "The native file ID already has an active download request."
            }
            activeDownloadRequests[fileId] = ownedRequestId
            if (range != null) {
                activeDownloadRangeRequests[fileId] = ownedRequestId
                activeDownloadRangeSpecs[ownedRequestId] = range
            }
            activeDownloadFileIds[ownedRequestId] = fileId
            expectedItemId?.let { activeDownloadMedia[ownedRequestId] = it }
            downloadRequested[fileId] = true
            downloadKinds[fileId] = DownloadKind.FULL
            onProgress?.let { downloadProgressCallbacks[ownedRequestId] = it }
        }
    }
    try {
        val sendRequest: ((String) -> Unit)? = requestId?.let { ownedRequestId ->
            { payload: String ->
                sendGuardedDownloadRequest(
                    id = id,
                    fileId = fileId,
                    expectedRequestId = ownedRequestId,
                    requireActiveRequest = true,
                    payload = payload,
                )
            }
        }
        val file = try {
            request(
                id,
                JSONObject()
                    .put("@type", "downloadFile")
                    .put("file_id", fileId)
                    .put("priority", priority)
                    .put("offset", range?.offset ?: 0L)
                    .put("limit", range?.limit ?: 0L)
                    .put("synchronous", true),
                sendRequest = sendRequest,
            )
        } catch (error: CancellationException) {
            // Coroutine cancellation is not a native cancellation. Keep the request handle
            // alive and start the guarded native cancellation before ownership can be cleared.
            if (ownsRequest && requestId != null && activeDownloadRequests[fileId] == requestId) {
                cancelDownloadAndForget(fileId, requestId)
            }
            throw error
        }
        val downloadedFileId = file.optInt("id", 0)
        if (downloadedFileId != fileId) {
            throw IllegalStateException("TDLib returned a different file than requested.")
        }
        val remote = file.optJSONObject("remote")
        val actualRemoteFileId = remote?.optString("id", "").orEmpty()
        val actualRemoteUniqueId = remote?.optString("unique_id", "").orEmpty()
        if (!isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedRemoteUniqueId)) {
            throw IllegalStateException("The downloaded file has a different remote unique ID.")
        }
        if (!isDownloadableRemoteId(actualRemoteFileId)) {
            throw IllegalStateException("The downloaded file is not a supported download target.")
        }
        val remoteIdMatches = isExpectedRemoteFile(actualRemoteFileId, expectedRemoteFileId) ||
            isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = fileId,
                downloadedNativeFileId = downloadedFileId,
                cachedRemoteFileId = expectedRemoteFileId,
                cachedRemoteUniqueId = expectedRemoteUniqueId,
                observedRemoteFileId = actualRemoteFileId,
                observedRemoteUniqueId = actualRemoteUniqueId,
            )
        if (!remoteIdMatches) {
            throw IllegalStateException(
                "The downloaded file has a different remote.id without stable identity verification.",
            )
        }
        if (updateGallery && range == null) {
            require(
                isPersistentRemoteFileIdentity(
                    fileId,
                    actualRemoteFileId,
                    actualRemoteUniqueId,
                ),
            ) { "TDLib returned an incomplete downloaded file identity." }
            val applied = applyFile(
                file = file,
                expectedClientId = id,
                expectedItemId = expectedItemId,
                expectedRemoteFileId = expectedRemoteFileId,
                expectedRemoteUniqueId = expectedRemoteUniqueId,
                expectedRequestId = requestId,
            )
            if (!applied) {
                throw IllegalStateException("The downloaded file could not be tied to the expected photo.")
            }
        }
        val local = file.optJSONObject("local") ?: return null
        val path = local.optString("path", "").orEmpty()
        if (range != null) {
            val localFile = File(path)
            val completed = local.optBoolean("is_downloading_completed", false)
            // expected_size is approximate; only exact size or a completed local file
            // length may be used for EOF clamping and range validation.
            val reportedSize = file.optLong("size", 0L)
            val readyRange = resolveTdlibFileRange(
                path = path,
                requestedOffset = range.offset,
                requestedLimit = range.limit,
                downloadOffset = local.optLong("download_offset", 0L),
                downloadedPrefixSize = local.optLong("downloaded_prefix_size", 0L),
                reportedSize = reportedSize,
                localFileLength = localFile.length(),
                completed = completed,
            )
            if (readyRange != null) {
                val reachedKnownEof = readyRange.fileSize > 0L &&
                    readyRange.offset >= readyRange.fileSize - readyRange.readyBytes
                reportDownloadProgress(
                    onProgress,
                    normalizedDownloadProgress(
                        downloadedBytes = readyRange.readyBytes,
                        totalBytes = range.limit,
                        completed = readyRange.readyBytes >= range.limit || reachedKnownEof,
                    ),
                )
                onRange?.invoke(readyRange)
            } else {
                reportDownloadProgress(onProgress, 0f)
            }
            // A partial range is never returned as a complete gallery original.
            return null
        }
        val result = path.takeIf {
            local.optBoolean("is_downloading_completed", false) == true &&
                File(it).isFile && File(it).length() > 0L
        }
        reportDownloadProgress(onProgress, if (result == null) 0f else 1f)
        return result
    } finally {
        if (ownsRequest && requestId != null) {
            downloadProgressCallbacks.remove(requestId)
            clearDownloadRequest(fileId, requestId)
        }
    }
}

internal fun AndroidTdlibController.setVisibleItemsImpl(items: List<VisibleMediaDownload>) {
    if (closeRequested.get() || logoutInProgress.get()) return
    val nextItems = withoutAmbiguousFileIds(
        items.filterNot {
            it.mediaId.startsWith("local:") || it.mediaId.startsWith("portable:")
        },
    ).associateBy { it.mediaId }
    synchronized(downloadStateLock) {
    val previousIds = visibleFileIds.keys.toSet()
    val nextIds = visibleDownloadFileIds(nextItems.values.toList())

    visibleMediaIds.clear()
    visibleItems.clear()
    nextItems.keys.forEach { visibleMediaIds[it] = true }
    nextItems.values.forEach { visibleItems[it.mediaId] = it }
    visibleFileIds.clear()
    nextIds.forEach { visibleFileIds[it] = true }

    offscreenFileIds(previousIds, nextItems.values.toList()).forEach { fileId ->
        // The file ID, not merely the media row, defines the download window. If a refresh
        // changed the ID, cancel the stale request and let the new snapshot queue its ID.
        val requestId = activeDownloadRequests[fileId]
        if (requestId != null) {
            cancelDownloadAndForget(fileId, requestId)
        } else {
            downloadRequested.remove(fileId)
            downloadKinds.remove(fileId)
            failedDownloads.remove(fileId)
            cancelDownload(fileId, null)
        }
    }
    // A refreshed numeric ID can differ from the ID in the last Room snapshot. Cancel the
    // current request as well when its media item has left the visible window.
    activeDownloadMedia.entries.filter { it.value !in nextItems.keys }.forEach { entry ->
        val requestId = entry.key
        val fileId = activeDownloadFileIds[requestId]
        if (fileId != null && activeDownloadRequests[fileId] == requestId) {
            cancelDownloadAndForget(fileId, requestId)
        } else if (fileId != null) {
            clearDownloadRequest(fileId, requestId)
        }
    }
    nextItems.values.forEachIndexed { index, item ->
        val fullReady = item.fullPath?.let { File(it).isFile } == true
        val thumbnailReady = item.thumbnailPath?.let { File(it).isFile } == true ||
            fullReady && item.fullFileId == item.thumbnailFileId
        // Videos are deliberately thumbnail-only in this window. Their original is
        // downloaded by the explicit player or share/save action, not by scrolling.
        val fullNeeded = item.kind != MediaKind.VIDEO && !fullReady
        val thumbnailNeeded = !thumbnailReady
        val thumbnailPriority = thumbnailDownloadPriority(index)
        val fullPriority = fullDownloadPriority(index)
        if ((fullNeeded && item.fullFileId <= 0) ||
            (thumbnailNeeded && item.thumbnailFileId <= 0)
        ) {
            refreshVisibleItem(item)
        }
        if (thumbnailNeeded && item.thumbnailFileId > 0) {
            enqueueDownload(item.thumbnailFileId, DownloadKind.THUMBNAIL, thumbnailPriority, item)
        }
        if (fullNeeded && item.fullFileId > 0 && item.fullFileId != item.thumbnailFileId) {
            enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority, item)
        } else if (fullNeeded && item.fullFileId > 0) {
            // A photo with only one size uses the same file for both stages.
            enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority, item)
        }
    }
    }
}

/** Resolves missing process-local IDs without issuing a download from a stale/empty ID. */

internal fun AndroidTdlibController.refreshVisibleItem(item: VisibleMediaDownload) {
    if (cacheCleanupMediaIds.containsKey(item.mediaId)) {
        refreshAttemptedMediaIds.remove(item.mediaId)
        return
    }
    if (item.mediaId.startsWith("local:") || item.mediaId.startsWith("portable:") ||
        item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId) ||
        refreshAttemptedMediaIds.containsKey(item.mediaId)
    ) return
    if (refreshingMediaIds.putIfAbsent(item.mediaId, true) != null) return
    if (refreshAttemptedMediaIds.putIfAbsent(item.mediaId, true) != null) {
        refreshingMediaIds.remove(item.mediaId)
        return
    }
    val generation = directDownloadGeneration.get()
    scope.launch {
        try {
            val id = clientId
            if (id == null) {
                // A pre-authorization visible snapshot must be retryable after ready.
                refreshAttemptedMediaIds.remove(item.mediaId)
                return@launch
            }
            // Visible refreshes are direct Room-writing operations too. Serialize them with
            // cache cleanup so an in-flight getMessage cannot restore a deleted cache path.
            directDownloadMutex.withLock {
                if (cacheCleanupMediaIds.containsKey(item.mediaId)) {
                    refreshAttemptedMediaIds.remove(item.mediaId)
                    return@withLock
                }
                requireDirectDownloadGeneration(generation)
                val fullReady = item.fullPath?.let { File(it).isFile } == true
                val thumbnailReady = item.thumbnailPath?.let { File(it).isFile } == true ||
                    fullReady && item.fullFileId == item.thumbnailFileId
                val fullNeeded = item.kind != MediaKind.VIDEO && !fullReady
                refreshMessageForDownload(
                    id = id,
                    chatId = item.chatId,
                    messageId = item.messageId,
                    expectedRemoteFileId = item.fullRemoteFileId.takeIf {
                        fullNeeded && it.isNotEmpty()
                    },
                    expectedRemoteUniqueId = item.fullRemoteUniqueId.takeIf {
                        fullNeeded && it.isNotEmpty()
                    },
                    expectedThumbnailRemoteFileId = item.thumbnailRemoteFileId.takeIf {
                        !thumbnailReady && it.isNotEmpty()
                    },
                    expectedThumbnailRemoteUniqueId = item.thumbnailRemoteUniqueId.takeIf {
                        !thumbnailReady && it.isNotEmpty()
                    },
                )
            }
        } catch (_: CancellationException) {
            // A later reconciliation or visible-window refresh can retry.
        } catch (error: Exception) {
            logGalleryDownloadFailure(error)
            // Keep the cached row; a later reconciliation can retry without deleting it.
        } catch (error: LinkageError) {
            logGalleryDownloadFailure(error)
            // Native failure likewise leaves the durable row untouched.
        } finally {
            if (directDownloadGeneration.get() != generation) {
                refreshAttemptedMediaIds.remove(item.mediaId)
            }
            refreshingMediaIds.remove(item.mediaId)
        }
    }
}

internal fun AndroidTdlibController.enqueueDownload(
    fileId: Int,
    kind: DownloadKind,
    priority: Int,
    item: VisibleMediaDownload,
) {
    if (closeRequested.get() || logoutInProgress.get() || fileId <= 0) return
    if (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId)) return
    val requestId = downloadRequestIds.incrementAndGet()
    synchronized(downloadStateLock) {
        if (closeRequested.get() || logoutInProgress.get() ||
            cacheCleanupMediaIds.containsKey(item.mediaId) ||
            !visibleFileIds.containsKey(fileId) || failedDownloads.containsKey(fileId)
        ) return
        // Do not overwrite the kind or ownership of an existing request for this native ID.
        if (activeDownloadRequests.containsKey(fileId)) return
        if (downloadRequested[fileId] == true) {
            // A queued marker without an active owner is stale; the new request ID will make
            // any old queue entry fail its generation check.
            downloadRequested.remove(fileId, true)
            downloadKinds.remove(fileId)
        }
        if (downloadRequested.putIfAbsent(fileId, true) != null) return
        downloadKinds[fileId] = kind
        activeDownloadRequests[fileId] = requestId
        activeDownloadMedia[requestId] = item.mediaId
        activeDownloadFileIds[requestId] = fileId
        if (downloadQueue.trySend(DownloadRequest(fileId, kind, priority, requestId, item)).isFailure) {
            activeDownloadRequests.remove(fileId, requestId)
            activeDownloadMedia.remove(requestId)
            activeDownloadFileIds.remove(requestId)
            downloadRequested.remove(fileId, true)
            downloadKinds.remove(fileId)
        }
    }
}

internal fun AndroidTdlibController.clearDownloadRequest(fileId: Int, requestId: Long) {
    synchronized(downloadStateLock) {
        downloadProgressCallbacks.remove(requestId)
        val currentFileId = activeDownloadFileIds[requestId] ?: fileId
        val currentOwner = activeDownloadRequests[currentFileId]
        val replacedByNewOwner = currentOwner != null && currentOwner != requestId
        // Native cancellation is still in flight while this request owns the ID. A different
        // owner proves that the old handle is stale and may be abandoned without touching the
        // replacement's state; an unowned handle remains fail-closed during cancellation.
        if (cancellingDownloadRequests.containsKey(requestId) && !replacedByNewOwner) return
        // A file ID can be reused by a newer request. Preserve a different owner's state,
        // but also clean stale queued state when this request's active entry is already gone.
        val originalOwner = activeDownloadRequests[fileId]
        if (currentOwner == requestId) activeDownloadRequests.remove(currentFileId, requestId)
        if (fileId != currentFileId && originalOwner == requestId) {
            activeDownloadRequests.remove(fileId, requestId)
        }
        if (activeDownloadRangeRequests[currentFileId] == requestId) {
            activeDownloadRangeRequests.remove(currentFileId, requestId)
        }
        if (fileId != currentFileId && activeDownloadRangeRequests[fileId] == requestId) {
            activeDownloadRangeRequests.remove(fileId, requestId)
        }
        activeDownloadRangeSpecs.remove(requestId)
        activeDownloadMedia.remove(requestId)
        activeDownloadFileIds.remove(requestId)

        fun clearFileState(id: Int, owner: Long?) {
            if (owner == null || owner == requestId) {
                downloadRequested.remove(id, true)
                downloadKinds.remove(id)
            }
        }
        clearFileState(currentFileId, currentOwner)
        if (fileId != currentFileId) clearFileState(fileId, originalOwner)
        if (replacedByNewOwner) {
            cancellingDownloadRequests.remove(requestId, true)
            cancelRequestedDownloadRequests.remove(requestId, true)
        }
    }
}

/** Finishes ownership cleanup only after native cancellation or a confirmed completed request. */

internal fun AndroidTdlibController.finishDownloadCancellation(fileId: Int, requestId: Long): Boolean {
    synchronized(downloadStateLock) {
        val trackedFileId = activeDownloadFileIds[requestId] ?: fileId
        val trackedOwner = activeDownloadRequests[trackedFileId]
        val originalOwner = activeDownloadRequests[fileId]
        if (trackedOwner != null && trackedOwner != requestId ||
            fileId != trackedFileId && originalOwner != null && originalOwner != requestId
        ) return false
        // Keep cancelRequested set until ownership is gone, so a worker cannot send a
        // replacement download in the small interval between these two cleanup steps.
        cancellingDownloadRequests.remove(requestId, true)
        clearDownloadRequest(trackedFileId, requestId)
        if (fileId != trackedFileId) clearDownloadRequest(fileId, requestId)
        downloadRequested.remove(trackedFileId, true)
        downloadKinds.remove(trackedFileId)
        failedDownloads.remove(trackedFileId, true)
        cancelRequestedDownloadRequests.remove(requestId, true)
        return true
    }
}

/** Keeps the request handle alive until native cancellation has completed. */

internal fun AndroidTdlibController.cancelDownloadAndForget(fileId: Int, requestId: Long) {
    val id = clientId ?: return
    val cancellation = CompletableDeferred<Unit>()
    var registered = false
    synchronized(downloadStateLock) {
        cancelRequestedDownloadRequests[requestId] = true
        if (!downloadCancellations.containsKey(requestId)) {
            // A marker without a deferred belongs to a failed earlier attempt. Keep it so the
            // worker stays paused, but allow this attempt to replace the completed waiter.
            cancellingDownloadRequests[requestId] = true
            downloadCancellations[requestId] = cancellation
            registered = true
        }
    }
    if (!registered) return
    scope.launch {
        val cancelledFileId = activeDownloadFileIds[requestId] ?: fileId
        var confirmed = false
        try {
            cancelDownloadAndWait(id, cancelledFileId, requestId)
            confirmed = true
        } catch (_: CancellationException) {
            // If a replacement owns the native ID, abandon only the stale old handle. If the
            // old request still owns it (or is unowned), clearDownloadRequest stays fail-closed.
            clearDownloadRequest(cancelledFileId, requestId)
        } catch (error: Exception) {
            logGalleryDownloadFailure(error)
            // Keep the marker: cache cleanup must retry or fail rather than delete under work.
        } catch (error: LinkageError) {
            logGalleryDownloadFailure(error)
            // Native failure likewise leaves the ownership handle in place.
        }
        try {
            if (confirmed && clientId == id && !closeRequested.get() && !logoutInProgress.get()) {
                val finished = finishDownloadCancellation(cancelledFileId, requestId)
                if (finished) {
                    // Reapply before waking cleanup waiters. If this creates a replacement
                    // request, cancelDownloadForItem observes it in the next quiescence round.
                    val snapshot = visibleItems.values.toList()
                    if (snapshot.isNotEmpty()) setVisibleItems(snapshot)
                }
            }
        } finally {
            downloadCancellations.remove(requestId, cancellation)
            cancellation.complete(Unit)
        }
    }
}

/** Sends only while the expected request generation still owns this native file ID. */

internal fun AndroidTdlibController.sendGuardedDownloadRequest(
    id: Int,
    fileId: Int,
    expectedRequestId: Long?,
    requireActiveRequest: Boolean,
    payload: String,
    allowCancellation: Boolean = false,
) {
    synchronized(downloadStateLock) {
        if (!allowCancellation && expectedRequestId != null &&
            cancelRequestedDownloadRequests.containsKey(expectedRequestId)
        ) {
            throw CancellationException("Download cancellation was requested.")
        }
        val currentRequestId = activeDownloadRequests[fileId]
        val allowed = when {
            requireActiveRequest -> currentRequestId == expectedRequestId
            expectedRequestId != null -> currentRequestId == null || currentRequestId == expectedRequestId
            else -> currentRequestId == null
        }
        if (!allowed) throw CancellationException("The download request generation changed.")
        JsonClient.send(id, payload)
    }
}

/** Waits for native cancellation before a caller removes the corresponding cache file. */

internal suspend fun AndroidTdlibController.cancelDownloadAndWait(
    id: Int,
    fileId: Int,
    expectedRequestId: Long,
) {
    if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
        throw CancellationException("The TDLib client generation changed during cancellation.")
    }
    try {
        request(
            id,
            JSONObject()
                .put("@type", "cancelDownloadFile")
                .put("file_id", fileId)
                .put("only_if_pending", false),
            allowFloodWait = false,
            sendRequest = { payload ->
                sendGuardedDownloadRequest(
                    id = id,
                    fileId = fileId,
                    expectedRequestId = expectedRequestId,
                    requireActiveRequest = true,
                    payload = payload,
                    allowCancellation = true,
                )
            },
        )
    } catch (error: TdlibRequestException) {
        // An already-completed or unknown native download cannot be cancelled; its request
        // ownership is still cleared by the caller, but other errors abort cache cleanup.
        if (error.code != 404) {
            logGalleryDownloadFailure(error)
            throw error
        }
    }
}

internal fun AndroidTdlibController.cancelDownload(fileId: Int, expectedRequestId: Long? = null) {
    val id = clientId ?: return
    // v1.8.72: false also stops requests already sent to the server; true would only
    // cancel work that has not started yet. The send guard prevents an old cancellation
    // from stopping a newer request which reused the same numeric ID.
    sendFireAndForget(
        id,
        JSONObject()
            .put("@type", "cancelDownloadFile")
            .put("file_id", fileId)
            .put("only_if_pending", false),
        reportErrors = false,
        allowFloodWait = false,
            sendRequest = { payload ->
                sendGuardedDownloadRequest(
                    id = id,
                    fileId = fileId,
                    expectedRequestId = expectedRequestId,
                    requireActiveRequest = false,
                    payload = payload,
                    allowCancellation = true,
                )
            },
    )
}

internal fun AndroidTdlibController.resetDownloadWorkers(preserveVisible: Boolean = false) {
    downloadWorkersJob?.cancel()
    downloadWorkersJob = null
    downloadWorkersStarted.set(false)
    val cancellationWaiters = downloadCancellations.values.toList()
    synchronized(downloadStateLock) {
        cancellingDownloadRequests.clear()
        cancelRequestedDownloadRequests.clear()
        downloadCancellations.clear()
        activeDownloadRequests.clear()
        activeDownloadRangeRequests.clear()
        activeDownloadRangeSpecs.clear()
        activeDownloadMedia.clear()
        activeDownloadFileIds.clear()
        downloadRequested.clear()
        downloadKinds.clear()
        downloadProgressCallbacks.clear()
        failedDownloads.clear()
        if (!preserveVisible) {
            visibleFileIds.clear()
            visibleMediaIds.clear()
            visibleItems.clear()
        }
        refreshingMediaIds.clear()
        refreshAttemptedMediaIds.clear()
        while (downloadQueue.tryReceive().isSuccess) {
            // Discard work belonging to the closed TDLib session.
        }
    }
    cancellationWaiters.forEach { it.complete(Unit) }
}

internal fun AndroidTdlibController.ensureDownloadWorkers() {
    // Called only after authorizationStateReady; visible items may queue earlier safely.
    if (!downloadWorkersStarted.compareAndSet(false, true)) return
    downloadWorkersJob = scope.launch {
        repeat(3) {
            launch {
                for (download in downloadQueue) {
                    val requestId = download.requestId
                    if (cancellingDownloadRequests.containsKey(requestId)) continue
                    // A stale queue entry must not clear or fail a newer request for the same file.
                    if (activeDownloadRequests[download.fileId] != requestId) {
                        clearDownloadRequest(download.fileId, requestId)
                        continue
                    }
                    val id = clientId
                    if (id == null || !visibleMediaIds.containsKey(download.media.mediaId) ||
                        downloadRequested[download.fileId] != true
                    ) {
                        clearDownloadRequest(download.fileId, requestId)
                        continue
                    }
                    var attemptedFileId = download.fileId
                    var attemptedItemId: String? = null
                    var attemptedRemoteId: String? = null
                    var attemptedRemoteUniqueId: String? = null
                    try {
                        if (cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                            // Keep the ownership handle until cleanup cancels it; clearing it
                            // here could authorize deletion while native work is still active.
                            throw CancellationException("This media row is being cache-cleaned.")
                        }
                        // getMessage is mandatory before every channel download. It refreshes
                        // both variants and clears a stored FAILED state for the new identity.
                        val expectedFullRemoteFileId = download.media.fullRemoteFileId.takeIf {
                            it.isNotEmpty()
                        }
                        val expectedFullRemoteUniqueId = download.media.fullRemoteUniqueId.takeIf {
                            it.isNotEmpty()
                        }
                        val expectedThumbnailRemoteFileId =
                            download.media.thumbnailRemoteFileId.takeIf { it.isNotEmpty() }
                        val expectedThumbnailRemoteUniqueId =
                            download.media.thumbnailRemoteUniqueId.takeIf { it.isNotEmpty() }
                        val refreshed = refreshMessageForDownload(
                            id = id,
                            chatId = download.media.chatId,
                            messageId = download.media.messageId,
                            expectedRemoteFileId = if (download.kind == DownloadKind.FULL) {
                                expectedFullRemoteFileId
                            } else {
                                null
                            },
                            expectedRemoteUniqueId = if (download.kind == DownloadKind.FULL) {
                                expectedFullRemoteUniqueId
                            } else {
                                null
                            },
                            expectedThumbnailRemoteFileId = if (
                                download.kind == DownloadKind.THUMBNAIL
                            ) {
                                expectedThumbnailRemoteFileId
                            } else {
                                null
                            },
                            expectedThumbnailRemoteUniqueId = if (
                                download.kind == DownloadKind.THUMBNAIL
                            ) {
                                expectedThumbnailRemoteUniqueId
                            } else {
                                null
                            },
                        )
                        if (cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                            throw CancellationException("This media row is being cache-cleaned.")
                        }
                        failedDownloads.remove(download.media.fullFileId)
                        failedDownloads.remove(download.media.thumbnailFileId)
                        val identities = when (download.kind) {
                            DownloadKind.FULL -> Triple(
                                refreshed.tdlibFileId,
                                refreshed.remoteFileId,
                                refreshed.remoteUniqueId,
                            )
                            DownloadKind.THUMBNAIL -> Triple(
                                refreshed.thumbnailFileId,
                                refreshed.thumbnailRemoteFileId,
                                refreshed.thumbnailRemoteUniqueId,
                            )
                        }
                        val fileId = identities.first
                        val remoteFileId = identities.second
                        val remoteUniqueId = identities.third
                        require(
                            isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId) &&
                                isDownloadableRemoteId(remoteFileId),
                        ) { "TDLib did not provide a downloadable persistent file identity." }
                        if (!visibleMediaIds.containsKey(download.media.mediaId) ||
                            activeDownloadRequests[download.fileId] != requestId
                        ) {
                            clearDownloadRequest(download.fileId, requestId)
                            continue
                        }
                        attemptedFileId = fileId
                        attemptedItemId = refreshed.id
                        attemptedRemoteId = remoteFileId
                        attemptedRemoteUniqueId = remoteUniqueId
                        if (fileId != download.fileId) {
                            val updatedMedia = download.media.copy(
                                fullFileId = refreshed.tdlibFileId,
                                thumbnailFileId = refreshed.thumbnailFileId,
                                fullPath = refreshed.localPath,
                                thumbnailPath = refreshed.thumbnailPath,
                                fullRemoteUniqueId = refreshed.remoteUniqueId,
                                thumbnailRemoteUniqueId = refreshed.thumbnailRemoteUniqueId,
                                fullRemoteFileId = refreshed.remoteFileId,
                                thumbnailRemoteFileId = refreshed.thumbnailRemoteFileId,
                            )
                            val requeue = synchronized(downloadStateLock) {
                                val existingRequest = activeDownloadRequests[fileId]
                                if (existingRequest == null) {
                                    // Native IDs are process-local. Do not leave the old
                                    // request registered under a stale ID.
                                    clearDownloadRequest(download.fileId, requestId)
                                    // No active owner exists, so any queued marker for the
                                    // refreshed ID is stale and must not suppress requeueing.
                                    downloadRequested.remove(fileId, true)
                                    downloadKinds.remove(fileId)
                                    failedDownloads.remove(fileId, true)
                                    visibleFileIds[fileId] = true
                                    true
                                } else {
                                    false
                                }
                            }
                            if (!requeue) {
                                throw IllegalStateException(
                                    "The refreshed numeric file ID is already in use.",
                                )
                            }
                            // Let the next visible snapshot reconcile the complete window.
                            enqueueDownload(fileId, download.kind, download.priority, updatedMedia)
                            continue
                        }
                        val requestStillCurrent = synchronized(downloadStateLock) {
                            if (activeDownloadRequests[download.fileId] == requestId) {
                                activeDownloadFileIds[requestId] = fileId
                                true
                            } else {
                                false
                            }
                        }
                        if (!requestStillCurrent) {
                            clearDownloadRequest(download.fileId, requestId)
                            continue
                        }
                        val downloaded = downloadFileById(
                            id = id,
                            fileId = fileId,
                            updateGallery = true,
                            expectedRemoteFileId = remoteFileId,
                            expectedRemoteUniqueId = remoteUniqueId,
                            expectedItemId = refreshed.id,
                            priority = download.priority,
                            expectedRequestId = requestId,
                        )
                        if (downloaded == null) {
                            throw IllegalStateException("TDLib did not complete the requested download.")
                        }
                        clearDownloadRequest(download.fileId, requestId)
                    } catch (error: CancellationException) {
                        if (!cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                            clearDownloadRequest(download.fileId, requestId)
                        }
                        if (!currentCoroutineContext().isActive) return@launch
                    } catch (error: Exception) {
                        logGalleryDownloadFailure(error)
                        val markFailure = synchronized(downloadStateLock) {
                            val duringCleanup = cacheCleanupMediaIds.containsKey(download.media.mediaId)
                            val stillCurrent = !duringCleanup && attemptedFileId == download.fileId &&
                                activeDownloadRequests[download.fileId] == requestId
                            if (!duringCleanup) clearDownloadRequest(download.fileId, requestId)
                            if (stillCurrent && visibleMediaIds.containsKey(download.media.mediaId) &&
                                clientId == id && !logoutInProgress.get() && !closeRequested.get()
                            ) {
                                failedDownloads[attemptedFileId] = true
                                true
                            } else {
                                false
                            }
                        }
                        if (markFailure) {
                            val itemId = attemptedItemId
                            val remoteFileId = attemptedRemoteId
                            val remoteUniqueId = attemptedRemoteUniqueId
                            if (itemId != null && remoteFileId != null && remoteUniqueId != null) {
                                try {
                                    // Never mark a different row through a reused numeric file ID.
                                    when (download.kind) {
                                        DownloadKind.THUMBNAIL ->
                                            mediaDao.markThumbnailDownloadFailedForIdentity(
                                                itemId = itemId,
                                                remoteUniqueId = remoteUniqueId,
                                                remoteFileId = remoteFileId,
                                                fileId = attemptedFileId,
                                                state = DownloadState.FAILED,
                                            )
                                        DownloadKind.FULL -> mediaDao.markDownloadFailedForIdentity(
                                            itemId = itemId,
                                            remoteUniqueId = remoteUniqueId,
                                            remoteFileId = remoteFileId,
                                            fileId = attemptedFileId,
                                            state = DownloadState.FAILED,
                                        )
                                    }
                                } catch (error: Exception) {
                                    logGalleryDownloadFailure(error)
                                    // The in-memory failure state remains bounded; a later
                                    // visible-window retry can reconcile the durable row.
                                }
                            }
                        }
                    } catch (error: LinkageError) {
                        logGalleryDownloadFailure(error)
                        if (!cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                            clearDownloadRequest(download.fileId, requestId)
                        }
                    }
                }
            }
        }
    }
    val expectedClientId = clientId
    scope.launch {
        if (clientId != expectedClientId) return@launch
        val snapshot = visibleItems.values.toList()
        if (clientId == expectedClientId && snapshot.isNotEmpty()) setVisibleItems(snapshot)
    }
}

internal fun AndroidTdlibController.onFileUpdated(file: JSONObject, clientId: Int) {
    scope.launch {
        try {
            applyFile(file, clientId)
        } catch (error: Exception) {
            logGalleryDownloadFailure(error)
            // A single malformed file update must not terminate the receive loop.
        }
    }
}

internal fun AndroidTdlibController.selectIdentityMatch(
    nativeItems: List<MediaItemEntity>,
    uniqueItems: List<MediaItemEntity>,
    remoteFileItems: List<MediaItemEntity>,
    remoteFileId: String,
    remoteUniqueId: String,
    fileId: Int,
    thumbnail: Boolean,
    expectedItem: MediaItemEntity? = null,
    expectedCachedRemoteFileId: String? = null,
): MediaItemEntity? {
    fun nativeId(item: MediaItemEntity): Int =
        if (thumbnail) item.thumbnailFileId else item.tdlibFileId

    fun uniqueId(item: MediaItemEntity): String =
        if (thumbnail) item.thumbnailRemoteUniqueId else item.remoteUniqueId

    fun remoteId(item: MediaItemEntity): String =
        if (thumbnail) item.thumbnailRemoteFileId else item.remoteFileId

    fun exactExpectedRow(item: MediaItemEntity): Boolean {
        val expected = expectedItem ?: return false
        val expectedRemoteId = if (thumbnail) expected.thumbnailRemoteFileId else expected.remoteFileId
        val expectedUniqueId = if (thumbnail) {
            expected.thumbnailRemoteUniqueId
        } else {
            expected.remoteUniqueId
        }
        return expected.id == item.id && expected.chatId == item.chatId &&
            expected.messageId == item.messageId && item.chatId != 0L &&
            isPersistentTdlibMessageId(item.messageId) && remoteId(item) == expectedRemoteId &&
            uniqueId(item) == expectedUniqueId
    }

    fun verifiedRotation(item: MediaItemEntity): Boolean {
        val nativeRotationVerified = isVerifiedRemoteIdRotationForNativeFile(
            requestedNativeFileId = nativeId(item),
            downloadedNativeFileId = fileId,
            cachedRemoteFileId = remoteId(item),
            cachedRemoteUniqueId = uniqueId(item),
            observedRemoteFileId = remoteFileId,
            observedRemoteUniqueId = remoteUniqueId,
        )
        if (nativeRotationVerified) return true
        return (expectedCachedRemoteFileId == null || expectedCachedRemoteFileId == remoteFileId ||
            expectedCachedRemoteFileId == remoteId(item)) &&
            isVerifiedRemoteIdRotation(
                remoteId(item),
                uniqueId(item),
                remoteFileId,
                remoteUniqueId,
                exactExpectedRow(item),
            )
    }

    val nativeMatches = if (fileId > 0) {
        // Local rows participate in collision detection even though they are not update targets.
        nativeItems.filter { nativeId(it) == fileId }
    } else {
        emptyList()
    }
    if (nativeMatches.size > 1) throw IllegalStateException("The numeric file ID is ambiguous.")
    val nativeMatch = nativeMatches.singleOrNull()
    if (nativeMatch != null) {
        if (uniqueId(nativeMatch) != remoteUniqueId ||
            remoteId(nativeMatch).isNotEmpty() && remoteId(nativeMatch) != remoteFileId &&
            !verifiedRotation(nativeMatch)
        ) {
            throw IllegalStateException(
                "The numeric file ID belongs to a different persistent identity.",
            )
        }
    }
    val uniqueMatches = uniqueItems.filter { uniqueId(it) == remoteUniqueId }
    val matches = (nativeMatches + uniqueMatches).distinctBy { it.id }
    if (matches.size > 1) throw IllegalStateException("The file identity matches multiple gallery rows.")
    val match = matches.singleOrNull() ?: return null
    if (isUnverifiedLegacyNumericIdentity(
            nativeId(match),
            uniqueId(match),
            remoteId(match),
        )
    ) {
        throw IllegalStateException("The legacy numeric identity must be refreshed before a file update.")
    }
    // remote.id is a download resolver, not a substitute for unique_id row matching. If it
    // belongs to another row, reject the update instead of choosing the native or unique match.
    if (remoteFileItems.any { it.id != match.id }) {
        throw IllegalStateException("The remote file ID belongs to a different gallery row.")
    }
    require(!match.isLocalCopy && !match.id.startsWith("local:") &&
        !match.id.startsWith("portable:")
    ) { "The file identity belongs to a protected local row." }
    if (!isValidRemoteUniqueId(uniqueId(match)) ||
        remoteId(match).isNotEmpty() && !isValidRemoteId(remoteId(match)) ||
        remoteId(match).isNotEmpty() && remoteId(match) != remoteFileId &&
        !verifiedRotation(match)
    ) {
        throw IllegalStateException("The cached file identity is malformed or has changed.")
    }
    return match
}

internal suspend fun AndroidTdlibController.applyFile(
    file: JSONObject,
    expectedClientId: Int,
    expectedItemId: String? = null,
    expectedRemoteFileId: String? = null,
    expectedRemoteUniqueId: String? = null,
    expectedRequestId: Long? = null,
): Boolean {
    if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return false
    val fileId = file.optInt("id", 0)
    val remote = file.optJSONObject("remote")
    val remoteFileId = remote?.optString("id", "").orEmpty()
    val remoteUniqueId = remote?.optString("unique_id", "").orEmpty()
    val expectedItem = if (expectedItemId != null) {
        mediaDao.itemById(expectedItemId)
    } else {
        null
    }
    if (expectedItemId != null && expectedItem == null) return false
    // A remote.id rotation is checked after the native ID, stable unique_id, expected row, and
    // collision lookups below. Rejecting it here would discard a valid download before those
    // checks can reconcile and persist the new remote.id.
    if (expectedRemoteUniqueId != null &&
        !isExpectedRemoteUniqueFile(remoteUniqueId, expectedRemoteUniqueId)
    ) return false
    if (expectedItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true) return false
    if (expectedRequestId != null && cancelRequestedDownloadRequests.containsKey(expectedRequestId)) {
        return false
    }
    // Every gallery file update must have both a persistent identity and a valid native ID.
    // A process-local numeric ID alone is not sufficient because TDLib can reuse it after restart.
    if (!isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId) ||
        !isDownloadableRemoteId(remoteFileId)
    ) return false
    val requestIsCurrent = expectedRequestId == null || synchronized(downloadStateLock) {
        activeDownloadRequests[fileId] == expectedRequestId
    }
    if (!requestIsCurrent) return false

    if (expectedItem?.let { it.isLocalCopy || it.id.startsWith("local:") || it.id.startsWith("portable:") } == true) {
        return false
    }
    // A numeric ID is process-local and may be reused. Check both lookup forms and both
    // variants before accepting either one: a conflicting numeric owner or duplicate
    // persistent match fails closed instead of being ignored in favor of the other lookup.
    val nativeFullItems = mediaDao.itemsByFileId(fileId)
    val nativeThumbnailItems = mediaDao.itemsByThumbnailFileId(fileId)
    val uniqueFullItems = mediaDao.itemsByRemoteUniqueId(remoteUniqueId)
    val uniqueThumbnailItems = mediaDao.itemsByThumbnailRemoteUniqueId(remoteUniqueId)
    val remoteFullItems = mediaDao.itemsByRemoteFileId(remoteFileId)
    val remoteThumbnailItems = mediaDao.itemsByThumbnailRemoteFileId(remoteFileId)
    fun requireUniqueOwners(items: List<MediaItemEntity>, description: String) {
        require(items.distinctBy { it.id }.size <= 1) {
            "The $description identity is ambiguous across gallery rows."
        }
    }
    requireUniqueOwners(nativeFullItems + nativeThumbnailItems, "numeric file")
    requireUniqueOwners(uniqueFullItems + uniqueThumbnailItems, "persistent unique")
    requireUniqueOwners(remoteFullItems + remoteThumbnailItems, "remote file")
    val fullMatch = selectIdentityMatch(
        nativeItems = nativeFullItems,
        uniqueItems = uniqueFullItems,
        remoteFileItems = remoteFullItems,
        remoteFileId = remoteFileId,
        remoteUniqueId = remoteUniqueId,
        fileId = fileId,
        thumbnail = false,
        expectedItem = expectedItem,
        expectedCachedRemoteFileId = expectedRemoteFileId,
    )
    val thumbnailMatch = selectIdentityMatch(
        nativeItems = nativeThumbnailItems,
        uniqueItems = uniqueThumbnailItems,
        remoteFileItems = remoteThumbnailItems,
        remoteFileId = remoteFileId,
        remoteUniqueId = remoteUniqueId,
        fileId = fileId,
        thumbnail = true,
        expectedItem = expectedItem,
        expectedCachedRemoteFileId = expectedRemoteFileId,
    )
    validateFileIdentityMatches(
        fullMatchId = fullMatch?.id,
        thumbnailMatchId = thumbnailMatch?.id,
        expectedItemId = expectedItemId,
    )
    val fullItem = fullMatch
    val thumbnailItem = thumbnailMatch
    if (fullItem == null && thumbnailItem == null) return false
    fun verifiedRotation(item: MediaItemEntity, thumbnail: Boolean): Boolean {
        val cachedRemoteId = if (thumbnail) item.thumbnailRemoteFileId else item.remoteFileId
        val cachedUniqueId = if (thumbnail) item.thumbnailRemoteUniqueId else item.remoteUniqueId
        val cachedNativeId = if (thumbnail) item.thumbnailFileId else item.tdlibFileId
        val nativeRotationVerified = isVerifiedRemoteIdRotationForNativeFile(
            requestedNativeFileId = cachedNativeId,
            downloadedNativeFileId = fileId,
            cachedRemoteFileId = cachedRemoteId,
            cachedRemoteUniqueId = cachedUniqueId,
            observedRemoteFileId = remoteFileId,
            observedRemoteUniqueId = remoteUniqueId,
        )
        if (nativeRotationVerified) return true
        val exactRow = expectedItem?.let { expected ->
            val expectedRemoteId = if (thumbnail) {
                expected.thumbnailRemoteFileId
            } else {
                expected.remoteFileId
            }
            val expectedUniqueId = if (thumbnail) {
                expected.thumbnailRemoteUniqueId
            } else {
                expected.remoteUniqueId
            }
            expected.id == item.id && expected.chatId == item.chatId &&
                expected.messageId == item.messageId && item.chatId != 0L &&
                isPersistentTdlibMessageId(item.messageId) && cachedRemoteId == expectedRemoteId &&
                cachedUniqueId == expectedUniqueId
        } == true
        return (expectedRemoteFileId == null || expectedRemoteFileId == remoteFileId ||
            expectedRemoteFileId == cachedRemoteId) &&
            isVerifiedRemoteIdRotation(
                cachedRemoteId,
                cachedUniqueId,
                remoteFileId,
                remoteUniqueId,
                exactRow,
            )
    }
    if (fullItem != null && fullItem.tdlibFileId != 0 && fullItem.tdlibFileId != fileId &&
        !(fullItem.remoteFileId != remoteFileId && verifiedRotation(fullItem, thumbnail = false)) ||
        thumbnailItem != null && thumbnailItem.thumbnailFileId != 0 &&
        thumbnailItem.thumbnailFileId != fileId &&
        !(thumbnailItem.thumbnailRemoteFileId != remoteFileId &&
            verifiedRotation(thumbnailItem, thumbnail = true))
    ) {
        throw IllegalStateException("The file identity changed before it could be applied.")
    }
    val local = file.optJSONObject("local") ?: return false
    val path = local.optString("path", "").takeIf { it.isNotEmpty() }
    val completed = local.optBoolean("is_downloading_completed", false)
    val active = local.optBoolean("is_downloading_active", false)
    val downloadOffset = local.optLong("download_offset", 0L)
    val progressMediaId = fullItem?.id
    val requestId = synchronized(downloadStateLock) {
        activeDownloadFileIds.entries.firstOrNull { (candidateRequestId, candidateFileId) ->
            candidateFileId == fileId &&
                activeDownloadRequests[fileId] == candidateRequestId &&
                (progressMediaId == null || activeDownloadMedia[candidateRequestId] == progressMediaId)
        }?.key
    }
    val range = requestId?.let { activeDownloadRangeSpecs[it] }
    if (range != null && requestId != null) {
        val callback = downloadProgressCallbacks[requestId]
        if (callback != null) {
            val availableEnd = saturatedAdd(downloadOffset, local.optLong("downloaded_prefix_size", 0L))
            val downloadedBytes = if (downloadOffset <= range.offset) {
                (availableEnd - range.offset).coerceIn(0L, range.limit)
            } else {
                0L
            }
            val fileSize = file.optLong("size", 0L).takeIf { it > 0L }
            val totalBytes = if (fileSize > 0L) {
                minOf(range.limit, (fileSize - range.offset).coerceAtLeast(0L))
            } else {
                range.limit
            }
            val rangeCompleted = completed || totalBytes > 0L && downloadedBytes >= totalBytes
            reportDownloadProgress(
                callback,
                normalizedDownloadProgress(downloadedBytes, totalBytes, rangeCompleted),
            )
        }
    } else if (progressMediaId != null) {
        val callback = requestId?.let { downloadProgressCallbacks[it] }
        if (callback != null) {
            val totalBytes = file.optLong("size", 0L).takeIf { it > 0L }
                ?: file.optLong("expected_size", 0L)
            val downloadedBytes = local.optLong("downloaded_prefix_size", 0L)
            val progress = normalizedDownloadProgress(
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                completed = completed,
            )
            // The next file update or the final response can report progress again.
            reportDownloadProgress(callback, progress)
        }
    }
    if (!completed && (activeDownloadRangeRequests[fileId] != null || downloadOffset != 0L)) {
        // A sparse range is not a complete gallery original. Do not let its updateFile
        // events overwrite the row's path or download state.
        return false
    }
    if (completed && (path == null || !File(path).isFile || File(path).length() <= 0L)) {
        // A late completion update must not resurrect a path after cache cleanup deleted it.
        return false
    }
    fun downloadUpdate(item: MediaItemEntity, thumbnail: Boolean): MediaDownloadUpdate? {
        val currentPath = if (thumbnail) item.thumbnailPath else item.localPath
        return when {
            completed && path != null -> {
                val dimensions = readDimensions(path, item.mimeType)
                MediaDownloadUpdate(
                    itemId = item.id,
                    remoteUniqueId = remoteUniqueId,
                    remoteFileId = remoteFileId,
                    fileId = fileId,
                    path = path,
                    state = DownloadState.DOWNLOADED,
                    width = dimensions.first,
                    height = dimensions.second,
                )
            }
            active -> MediaDownloadUpdate(
                itemId = item.id,
                remoteUniqueId = remoteUniqueId,
                remoteFileId = remoteFileId,
                fileId = fileId,
                path = currentPath,
                state = DownloadState.DOWNLOADING,
            )
            else -> null
        }
    }
    val fullUpdate = fullItem?.let { downloadUpdate(it, thumbnail = false) }
    val thumbnailUpdate = thumbnailItem?.let { downloadUpdate(it, thumbnail = true) }
    if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return false
    if (fullItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true ||
        thumbnailItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true
    ) return false
    val applied = if (fullUpdate != null || thumbnailUpdate != null) {
        mediaDao.applyDownloadForIdentity(
            fullUpdate,
            thumbnailUpdate,
            expectedRow = expectedItem,
        )
    } else {
        false
    }
    if (clientId != expectedClientId) return false
    if (completed && applied) {
        // Face indexing is independent of the Phase 7 smart index and is a no-op unless
        // the user opted in and installed a verified model.
        if (fullItem != null && path != null) faceIndexingController.schedule()
        fullItem?.let { item ->
            if (item.smartStatus != "INDEXED" && item.smartStatus != "INDEXING" && path != null) {
                // A newly available file can revive a missing/skipped row. Do not erase the
                // durable attempt/backoff state of an ordinary FAILED row on every download.
                if (item.smartStatus == "SKIPPED") {
                    mediaDao.markSmartIndexPending(item.id)
                }
                phase5WorkScheduler.scheduleSmartIndex()
            }
        }
        if (expectedRequestId == null) {
            // Asynchronous file updates may complete an unowned download. Never clear state
            // belonging to an active request; its worker owns that request's lifecycle.
            synchronized(downloadStateLock) {
                fun clearIfUnowned(id: Int) {
                    if (activeDownloadRequests[id] == null) {
                        downloadRequested.remove(id, true)
                        failedDownloads.remove(id, true)
                    }
                }
                clearIfUnowned(fileId)
                fullItem?.let { item ->
                    if (item.tdlibFileId != 0) clearIfUnowned(item.tdlibFileId)
                }
                thumbnailItem?.let { item ->
                    if (item.thumbnailFileId != 0) clearIfUnowned(item.thumbnailFileId)
                }
            }
        }
    }
    return applied
}

internal fun AndroidTdlibController.readDimensions(path: String, mimeType: String): Pair<Int, Int> {
    if (!mimeType.startsWith("image/") || !File(path).isFile) return 0 to 0
    return try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.outWidth to options.outHeight
    } catch (error: Exception) {
        logGalleryDownloadFailure(error)
        0 to 0
    }
}
