package com.mygallery.tdlib

import androidx.work.ExistingWorkPolicy
import com.mygallery.core.tdlib.VisibleMediaDownload
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Shared internal values used by the controller's responsibility-specific handlers. */

internal data class ResolvedFileIdentity(
    val nativeFileId: Int,
    val remoteFileId: String,
    val remoteUniqueId: String,
)

internal enum class DownloadKind {
    FULL,
    THUMBNAIL,
}

internal data class DownloadRequest(
    val fileId: Int,
    val kind: DownloadKind,
    val priority: Int,
    val requestId: Long,
    val media: VisibleMediaDownload,
)

internal class PendingRequest(
    val clientId: Int,
    val body: String,
    val result: CompletableDeferred<JSONObject>,
    val allowFloodWait: Boolean,
    val sendRequest: (String) -> Unit,
) {
    val retryScheduled = AtomicBoolean(false)
}

internal class TdlibRequestException(
    val code: Int,
    val tdMessage: String,
) : Exception("TDLib could not complete this request.") {
    fun requiresMembership(): Boolean {
        if (code != 400 && code != 403) return false
        return listOf(
            "Can't access the chat",
            "CHAT_PRIVATE",
            "USER_NOT_PARTICIPANT",
            "CHAT_NOT_INVITED",
        ).any { tdMessage.contains(it) }
    }
}

internal const val PAGE_SIZE = 50
internal const val PHOTO_FILTER = "searchMessagesFilterPhoto"
internal const val DOCUMENT_FILTER = "searchMessagesFilterDocument"
internal const val VIDEO_FILTER = "searchMessagesFilterVideo"
internal val CHANNEL_HISTORY_FILTERS = listOf(PHOTO_FILTER, DOCUMENT_FILTER, VIDEO_FILTER)
internal const val MAX_SAVED_HISTORY_PAGES = 100
internal const val MAX_DOWNLOAD_CANCELLATION_ROUNDS = 16
internal const val DOWNLOAD_LOCK_TIMEOUT_MS = 30_000L
internal const val CHANNEL_SYNC_WORK = "channel-full-reconciliation"
internal val CHANNEL_SYNC_EXISTING_WORK_POLICY = ExistingWorkPolicy.APPEND_OR_REPLACE
internal const val GALLERY_SYNC_LOG_TAG = "GallerySync"

/** Logs only safe state and exception-type metadata, never TDLib payloads or exception messages. */
internal fun logGallerySync(workerState: String, error: Throwable? = null) {
    val exceptionType = error?.javaClass?.simpleName?.ifEmpty { "unknown" } ?: "none"
    android.util.Log.i(
        GALLERY_SYNC_LOG_TAG,
        "workerState=$workerState exceptionType=$exceptionType",
    )
}
