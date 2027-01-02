package com.mygallery.core.tdlib

import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.PortableArchiveReference
import kotlinx.coroutines.flow.StateFlow
import java.io.File

enum class TdlibStatus {
    IDLE,
    STARTING,
    WAITING_FOR_PARAMETERS,
    WAITING_FOR_API_CREDENTIALS,
    WAITING_FOR_PHONE_NUMBER,
    WAITING_FOR_CODE,
    WAITING_FOR_PASSWORD,
    AUTHENTICATING,
    READY,
    LOGGING_OUT,
    CLOSING,
    CLOSED,
    ERROR,
}

data class TdlibState(
    val status: TdlibStatus = TdlibStatus.IDLE,
    val authorizationState: String? = null,
    val message: String? = null,
    /** Positive when TDLib supplied authorizationStateWaitCode.code_length. */
    val codeLength: Int? = null,
)

/** The independently downloadable sources needed by one visible grid tile. */
data class VisibleMediaDownload(
    val mediaId: String,
    val fullFileId: Int = 0,
    val thumbnailFileId: Int = 0,
    val fullPath: String? = null,
    val thumbnailPath: String? = null,
    val chatId: Long = 0L,
    val messageId: Long = 0L,
    val fullRemoteUniqueId: String = "",
    val thumbnailRemoteUniqueId: String = "",
    /** TDLib remote.id values used only for getRemoteFile resolution. */
    val fullRemoteFileId: String = "",
    val thumbnailRemoteFileId: String = "",
    /** Videos contribute only their thumbnail to the scrolling download window. */
    val kind: MediaKind = MediaKind.PHOTO,
)

enum class ChannelSyncStatus {
    IDLE,
    RESOLVING_CHANNEL,
    SYNCING,
    COMPLETE,
    ERROR,
}

data class ChannelSyncState(
    val status: ChannelSyncStatus = ChannelSyncStatus.IDLE,
    val chatId: Long? = null,
    val indexedCount: Int = 0,
    val totalMessages: Int? = null,
    val message: String? = null,
    /** Safe worker-state name for diagnostics; never a work ID or request payload. */
    val workerState: String = "UNKNOWN",
    /** Last application-authored error, safe to include in a user-initiated report. */
    val lastError: String? = null,
)

/** Safe, application-authored guidance shared by backup denial paths. */
const val DOCUMENT_POSTING_PERMISSION_MESSAGE =
    "Channel posting is not allowed. Ask the channel owner or an administrator with Post messages permission."

/** A Saved Messages document location with a persistent server ID and authenticated archive identity. */
data class SavedMessagesArchive(
    val chatId: Long,
    val messageId: Long,
    val reference: PortableArchiveReference,
    val byteCount: Long,
    val remoteUniqueId: String = "",
    val remoteFileId: String = "",
)

/** App-module TDLib implementation is bound to this contract for feature ViewModels. */
interface TdlibController {
    val state: StateFlow<TdlibState>
    val syncState: StateFlow<ChannelSyncState>

    /** Idempotent; safe to call from Application.onCreate and after a completed logout. */
    fun start()

    /**
     * Saves app-entered Telegram API credentials and restarts TDLib with them.
     * Lightweight test doubles can retain the default unsupported implementation.
     */
    suspend fun saveTelegramApiCredentials(apiId: String, apiHash: String) {
        throw UnsupportedOperationException("Telegram connection setup is not available.")
    }

    suspend fun submitPhoneNumber(phoneNumber: String)

    suspend fun submitAuthenticationCode(code: String)

    suspend fun submitPassword(password: String)

    /** Starts or resumes channel synchronization in the application background scope. */
    fun syncChannel()

    /**
     * Sets the visible grid window. Off-window downloads are cancelled and stale queued work
     * is skipped. Repeated calls with the same window are idempotent.
     */
    fun setVisibleItems(items: List<VisibleMediaDownload>) {
        // Optional for lightweight test doubles; AndroidTdlibController implements the policy.
    }

    /** True only for a current creator or an administrator with Post messages permission. */
    suspend fun canPostDocuments(): Boolean = false

    /** Uploads an original local file as a document and verifies its remote identity. */
    suspend fun uploadDocument(
        path: String,
        fileName: String,
        mimeType: String,
        onProgress: suspend (Int) -> Unit = {},
        onMessageSent: suspend (Long) -> Unit = {},
        caption: String = fileName,
        onSendStarted: suspend () -> Unit = {},
    ): UploadedDocument = throw UnsupportedOperationException("Channel upload is not available.")

    /**
     * Finds and verifies an existing backup document without sending a new message. A null result
     * means both local outgoing history and channel search found no matching marker. If a matching
     * message exists but cannot be verified, this method throws instead of returning null.
     */
    suspend fun findUploadedDocument(
        idempotencyToken: String,
        expectedSize: Long,
        onProgress: suspend (Int) -> Unit = {},
        onMessageSent: suspend (Long) -> Unit = {},
    ): UploadedDocument? = throw UnsupportedOperationException("Document recovery is not available.")

    /** Re-checks a previously sent persistent message ID without uploading the local file again. */
    suspend fun verifyDocument(messageId: Long, expectedSize: Long): UploadedDocument =
        throw UnsupportedOperationException("Document verification is not available.")

    /** Deletes channel messages only after the caller has enforced the trash recovery window. */
    suspend fun deleteChannelMessages(chatId: Long, messageIds: List<Long>) {
        throw UnsupportedOperationException("Channel deletion is not available.")
    }

    /** Downloads an original file and returns its local path, or null when no native file exists. */
    suspend fun downloadOriginal(fileId: Int): String? {
        throw UnsupportedOperationException("TDLib download is not available.")
    }

    /** Identity-aware overload used by gallery callers; lightweight test doubles retain the old API. */
    suspend fun downloadOriginal(item: MediaItem): String? = when {
        // A process-local numeric ID is never sufficient without a verified remote.id identity.
        isPersistentRemoteFileIdentity(
            item.tdlibFileId,
            item.remoteFileId,
            item.remoteUniqueId,
        ) && isDownloadableRemoteId(item.remoteFileId) ->
            downloadOriginalByRemoteId(item.remoteFileId)
        else -> null
    }

    /** Downloads a complete original while reporting a normalized 0..1 progress value. */
    suspend fun downloadOriginalWithProgress(
        item: MediaItem,
        onProgress: (Float) -> Unit,
    ): String? {
        onProgress(0f)
        val path = downloadOriginal(item)
        onProgress(if (path == null) 0f else 1f)
        return path
    }

    /**
     * Resolves a ready range for streaming. The default keeps lightweight implementations
     * functional by reading a complete original; Android overrides this with TDLib ranges.
     */
    suspend fun downloadOriginalRange(
        item: MediaItem,
        offset: Long,
        limit: Long,
        onProgress: (Float) -> Unit = {},
    ): TdlibFileRange? {
        require(offset >= 0L && limit > 0L) { "A non-negative offset and positive limit are required." }
        val path = downloadOriginalWithProgress(item, onProgress) ?: return null
        val file = File(path)
        val fileSize = file.length()
        if (!file.isFile || fileSize <= 0L || offset > fileSize ||
            item.byteCount > 0L && fileSize != item.byteCount
        ) return null
        val readyBytes = limit.coerceAtMost(fileSize - offset)
        return TdlibFileRange(
            path = path,
            offset = offset,
            readyBytes = readyBytes,
            fileSize = fileSize,
            completed = true,
        )
    }

    /**
     * Cancels one active player download without waiting for the cache-cleanup mutex.
     * Implementations must retain request ownership until native cancellation is confirmed.
     */
    fun cancelPlayerDownload(item: MediaItem) {
        throw UnsupportedOperationException("Player download cancellation is not available.")
    }

    /**
     * Cancels active work for one stable gallery row before its cache file is removed.
     * Implementations must not cancel a reused native ID without request ownership. The default
     * fails closed: an implementation without download tracking cannot authorize cache deletion.
     */
    suspend fun cancelDownloadForItem(item: MediaItem) {
        throw UnsupportedOperationException("Download cancellation tracking is not available.")
    }

    /**
     * Runs a cache deletion after all owned downloads are quiescent and while new work for these
     * rows is suppressed. The default preserves the fail-closed cancellation contract; Android's
     * implementation also holds its direct-download lock through [block].
     */
    suspend fun <T> withCacheCleanup(items: List<MediaItem>, block: suspend () -> T): T {
        require(items.isNotEmpty()) { "Cache cleanup requires at least one stable media row." }
        items.forEach { cancelDownloadForItem(it) }
        return block()
    }

    /** Resolves TDLib remote.id when the process-local file ID is no longer known. */
    suspend fun downloadOriginalByRemoteId(remoteFileId: String): String? {
        throw UnsupportedOperationException("TDLib remote-ID download is not available.")
    }

    /** Uploads actual archive bytes to the current user's Saved Messages private chat. */
    suspend fun uploadSavedMessagesArchive(
        path: String,
        archiveId: String,
        sha256: String,
    ): SavedMessagesArchive = throw UnsupportedOperationException("Saved Messages upload is not available.")

    /** Lists only documents carrying the exact portable-archive caption marker. */
    suspend fun listSavedMessagesArchives(): List<SavedMessagesArchive> =
        throw UnsupportedOperationException("Saved Messages recovery is not available.")

    /** Downloads and returns a complete local archive; callers must verify its hash before import. */
    suspend fun downloadSavedMessagesArchive(archive: SavedMessagesArchive): String =
        throw UnsupportedOperationException("Saved Messages download is not available.")

    /** Logs out of TDLib and clears the local gallery and synchronization cache. */
    fun logout()

    /** Sends TDLib close and stops delivering updates. Safe when initialization failed. */
    fun close()
}
