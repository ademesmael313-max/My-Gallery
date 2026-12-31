package com.mygallery.tdlib

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity
import com.mygallery.core.tdlib.isValidRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.data.local.MediaItemEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** Maps the pinned TDLib v1.8.72 JSON objects without generated TdApi classes. */
internal object TdlibMessageMapper {
    fun toMediaItem(message: JSONObject, expectedChatId: Long? = null): MediaItemEntity? {
        val chatId = message.optLong("chat_id", 0L)
        if (chatId == 0L || expectedChatId != null && chatId != expectedChatId) return null
        val messageId = message.optLong("id", 0L)
        if (messageId == 0L) return null
        val content = message.optJSONObject("content") ?: return null

        val media = when (content.optString("@type", "")) {
            "messagePhoto" -> photoMedia(content.optJSONObject("photo"))
            "messageDocument" -> imageDocumentMedia(content.optJSONObject("document"))
            else -> null
        } ?: return null

        val file = media.file
        val remote = file.optJSONObject("remote") ?: return null
        val local = file.optJSONObject("local")
        val completed = local?.optBoolean("is_downloading_completed", false) == true
        val active = local?.optBoolean("is_downloading_active", false) == true
        val path = local?.optString("path", "")?.takeIf { it.isNotEmpty() }
        val downloadedPath = path.takeIf { completed }
        val size = file.optLong("size", 0L).takeIf { it > 0L }
            ?: file.optLong("expected_size", 0L)
        val caption = content.optJSONObject("caption")?.optString("text", "").orEmpty()
        val thumbnail = media.thumbnail
        val thumbnailFile = thumbnail?.file
        val thumbnailLocal = thumbnailFile?.optJSONObject("local")
        val thumbnailCompleted = thumbnailLocal?.optBoolean("is_downloading_completed", false) == true
        val thumbnailActive = thumbnailLocal?.optBoolean("is_downloading_active", false) == true
        val thumbnailDownloadedPath = thumbnailLocal?.optString("path", "")?.takeIf {
            it.isNotEmpty() && thumbnailCompleted
        }
        val mini = media.minithumbnail

        return MediaItemEntity(
            id = "$chatId:$messageId",
            chatId = chatId,
            messageId = messageId,
            takenAt = message.optLong("date", 0L) * 1_000L,
            width = media.width,
            height = media.height,
            localPath = downloadedPath,
            remoteUniqueId = remote.optString("unique_id", ""),
            remoteFileId = remote.optString("id", ""),
            tdlibFileId = file.optInt("id", 0),
            mimeType = media.mimeType,
            byteCount = size,
            kind = MediaKind.PHOTO,
            downloadState = when {
                downloadedPath != null -> DownloadState.DOWNLOADED
                active -> DownloadState.DOWNLOADING
                else -> DownloadState.NOT_DOWNLOADED
            },
            caption = caption,
            fileName = media.fileName,
            isCompressedPhoto = content.optString("@type", "") == "messagePhoto",
            albumId = message.optLong("media_album_id", 0L),
            editDate = message.optLong("edit_date", 0L) * 1_000L,
            minithumbnail = mini?.optString("data", "").orEmpty(),
            minithumbnailWidth = mini?.optInt("width", 0) ?: 0,
            minithumbnailHeight = mini?.optInt("height", 0) ?: 0,
            thumbnailPath = thumbnailDownloadedPath,
            thumbnailRemoteUniqueId = thumbnailFile?.optJSONObject("remote")
                ?.optString("unique_id", "").orEmpty(),
            thumbnailRemoteFileId = thumbnailFile?.optJSONObject("remote")
                ?.optString("id", "").orEmpty(),
            thumbnailFileId = thumbnailFile?.optInt("id", 0) ?: 0,
            thumbnailWidth = thumbnail?.width ?: 0,
            thumbnailHeight = thumbnail?.height ?: 0,
            thumbnailDownloadState = when {
                thumbnailDownloadedPath != null -> DownloadState.DOWNLOADED
                thumbnailActive -> DownloadState.DOWNLOADING
                else -> DownloadState.NOT_DOWNLOADED
            },
        )
    }

    private fun photoMedia(photo: JSONObject?): Media? {
        photo ?: return null
        val sizes = photo.optJSONArray("sizes") ?: return null
        val candidates = buildList<PhotoSize> {
            for (index in 0 until sizes.length()) {
                val candidate = sizes.optJSONObject(index) ?: return null
                val file = candidate.optJSONObject("photo") ?: return null
                val width = candidate.optInt("width", 0)
                val height = candidate.optInt("height", 0)
                if (width <= 0 || height <= 0) return null
                add(PhotoSize(file = file, width = width, height = height))
            }
        }
        if (candidates.isEmpty()) return null
        val full = candidates.maxWithOrNull(
            compareBy<PhotoSize> { it.width.toLong() * it.height.toLong() }
                .thenBy { it.file.optLong("size", 0L) },
        ) ?: return null
        // Photos have no thumbnail object in v1.8.72. Use a modest photoSize for the grid,
        // falling back to the only/full file when Telegram supplied just one variant.
        val thumbnail = if (candidates.size > 1) {
            candidates.filter { it !== full }.minByOrNull {
                abs(it.width.toLong() * it.height.toLong() - 320L * 320L)
            } ?: full
        } else {
            full
        }
        if (!hasValidRemoteIdentity(full.file) || !hasValidRemoteIdentity(thumbnail.file) ||
            full.file.optInt("id", 0) < 0 || thumbnail.file.optInt("id", 0) < 0
        ) {
            return null
        }
        return Media(
            file = full.file,
            width = full.width,
            height = full.height,
            mimeType = "image/jpeg",
            minithumbnail = photo.optJSONObject("minithumbnail"),
            thumbnail = thumbnail.toThumbnail(),
        )
    }

    private fun imageDocumentMedia(document: JSONObject?): Media? {
        document ?: return null
        val mimeType = document.optString("mime_type", "").lowercase(Locale.ROOT)
        if (!mimeType.startsWith("image/")) return null
        val thumbnail = document.optJSONObject("thumbnail")
        val thumbnailValue = document.opt("thumbnail")
        // TDLib's JSON generator omits null custom object fields; explicit null is also valid.
        if (thumbnailValue != null && thumbnailValue != JSONObject.NULL && thumbnail == null) {
            return null
        }
        val thumbnailFile = if (thumbnail != null) {
            thumbnail.optJSONObject("file") ?: return null
        } else {
            null
        }
        val documentFile = document.optJSONObject("document") ?: return null
        if (!hasValidRemoteIdentity(documentFile) || documentFile.optInt("id", 0) < 0 ||
            thumbnailFile != null &&
                (!hasValidRemoteIdentity(thumbnailFile) || thumbnailFile.optInt("id", 0) < 0)
        ) return null
        return Media(
            file = documentFile,
            // Document has no full-size dimension fields in v1.8.72. Thumbnail dimensions
            // are the only dimensions supplied before the image is decoded after download.
            width = thumbnail?.optInt("width", 0) ?: 0,
            height = thumbnail?.optInt("height", 0) ?: 0,
            mimeType = mimeType,
            fileName = document.optString("file_name", "").orEmpty(),
            minithumbnail = document.optJSONObject("minithumbnail"),
            thumbnail = thumbnailFile?.let { file ->
                ThumbnailSource(
                    file = file,
                    width = thumbnail?.optInt("width", 0) ?: 0,
                    height = thumbnail?.optInt("height", 0) ?: 0,
                )
            },
        )
    }

    /**
     * A parsed file may legitimately have an unknown remote.id or unique_id. Keep those blank
     * values instead of discarding the message; the sync/download layers decide whether the
     * resulting identity is complete enough to persist or use. A native ID alone is usable for
     * resolving the file, while a unique_id alone cannot resolve a missing native ID.
     */
    private fun hasValidRemoteIdentity(file: JSONObject?): Boolean {
        val remote = file?.optJSONObject("remote") ?: return false
        val nativeFileId = file.optInt("id", 0)
        val remoteFileId = remote.optString("id", "")
        val remoteUniqueId = remote.optString("unique_id", "")
        if (nativeFileId < 0 ||
            remoteFileId.isNotEmpty() && !isValidRemoteId(remoteFileId) ||
            remoteUniqueId.isNotEmpty() && !isValidRemoteUniqueId(remoteUniqueId)
        ) return false
        return nativeFileId > 0 || remoteFileId.isNotEmpty() || remoteUniqueId.isNotEmpty()
    }

    private data class PhotoSize(
        val file: JSONObject,
        val width: Int,
        val height: Int,
    ) {
        fun toThumbnail() = ThumbnailSource(file, width, height)
    }

    private data class ThumbnailSource(
        val file: JSONObject,
        val width: Int,
        val height: Int,
    )

    private data class Media(
        val file: JSONObject,
        val width: Int,
        val height: Int,
        val mimeType: String,
        val fileName: String = "",
        val minithumbnail: JSONObject? = null,
        val thumbnail: ThumbnailSource? = null,
    )
}

/** A gallery row needs a persistent full identity and, when present, a thumbnail identity. */
internal fun hasPersistentGalleryIdentity(item: MediaItemEntity): Boolean {
    fun validRemote(
        nativeFileId: Int,
        remoteFileId: String,
        remoteUniqueId: String,
    ): Boolean = isPersistentRemoteFileIdentity(nativeFileId, remoteFileId, remoteUniqueId)

    val fullValid = validRemote(item.tdlibFileId, item.remoteFileId, item.remoteUniqueId)
    val thumbnailAbsent = item.thumbnailFileId == 0 &&
        item.thumbnailRemoteFileId.isEmpty() && item.thumbnailRemoteUniqueId.isEmpty()
    val thumbnailValid = validRemote(
        item.thumbnailFileId,
        item.thumbnailRemoteFileId,
        item.thumbnailRemoteUniqueId,
    )
    return fullValid && (thumbnailAbsent || thumbnailValid)
}

/**
 * A fresh response may still need getFile/getRemoteFile to resolve missing metadata. A positive
 * native ID can be queried directly; otherwise a non-URL remote.id is required. A unique_id by
 * itself is retained for matching but cannot resolve a missing native file ID.
 */
internal fun hasResolvableGalleryIdentity(item: MediaItemEntity): Boolean {
    fun validRemote(
        nativeFileId: Int,
        remoteFileId: String,
        remoteUniqueId: String,
    ): Boolean {
        if (nativeFileId < 0 ||
            remoteFileId.isNotEmpty() && !isValidRemoteId(remoteFileId) ||
            remoteUniqueId.isNotEmpty() && !isValidRemoteUniqueId(remoteUniqueId)
        ) return false
        return nativeFileId > 0 || isDownloadableRemoteId(remoteFileId)
    }

    val fullValid = validRemote(item.tdlibFileId, item.remoteFileId, item.remoteUniqueId)
    val thumbnailAbsent = item.thumbnailFileId == 0 &&
        item.thumbnailRemoteFileId.isEmpty() && item.thumbnailRemoteUniqueId.isEmpty()
    val thumbnailValid = validRemote(
        item.thumbnailFileId,
        item.thumbnailRemoteFileId,
        item.thumbnailRemoteUniqueId,
    )
    return fullValid && (thumbnailAbsent || thumbnailValid)
}

/**
 * History/live writes need complete persistent and process-local IDs plus a downloadable remote.id.
 * URL-only evidence remains identifiable but is not written as a complete channel download row.
 */
internal fun hasCompleteGalleryIdentity(item: MediaItemEntity): Boolean {
    val fullComplete = item.tdlibFileId > 0 && isDownloadableRemoteId(item.remoteFileId)
    val thumbnailAbsent = item.thumbnailFileId == 0 &&
        item.thumbnailRemoteFileId.isEmpty() && item.thumbnailRemoteUniqueId.isEmpty()
    val thumbnailComplete = thumbnailAbsent ||
        item.thumbnailFileId > 0 && isDownloadableRemoteId(item.thumbnailRemoteFileId)
    return fullComplete && thumbnailComplete && hasPersistentGalleryIdentity(item)
}

internal fun isGalleryMessage(message: JSONObject): Boolean {
    val content = message.optJSONObject("content") ?: return false
    return when (content.optString("@type", "")) {
        "messagePhoto" -> true
        "messageDocument" -> content.optJSONObject("document")
            ?.optString("mime_type", "")?.lowercase(Locale.ROOT)?.startsWith("image/") == true
        else -> false
    }
}

/** Only positively recognized non-gallery content can authorize non-media cleanup. */
private val knownNonGalleryContentTypes = setOf(
    "messageText",
    "messageRichMessage",
    "messageAnimation",
    "messageAudio",
    "messageVideo",
    "messageVideoNote",
    "messageVoiceNote",
    "messageSticker",
    "messageLocation",
    "messageVenue",
    "messageContact",
    "messageDice",
    "messageGame",
    "messagePoll",
    "messageInvoice",
    "messageCall",
    "messageGroupCall",
    "messageVideoChatScheduled",
    "messageVideoChatStarted",
    "messageVideoChatEnded",
    "messagePollOptionAdded",
    "messagePollOptionDeleted",
    "messageChatChangeTitle",
    "messageChatChangePhoto",
    "messageChatDeletePhoto",
    "messagePinMessage",
    "messageScreenshotTaken",
    "messageGameScore",
    "messagePaymentSuccessful",
    "messagePaymentSuccessfulBot",
    "messagePaymentRefunded",
    "messageContactRegistered",
)

internal fun isKnownNonGalleryMessage(message: JSONObject): Boolean {
    val content = message.optJSONObject("content") ?: return false
    val type = content.optString("@type", "")
    if (type == "messageDocument") {
        val document = content.optJSONObject("document") ?: return false
        val mimeType = document.optString("mime_type", "").lowercase(Locale.ROOT)
        return mimeType.isNotBlank() && !mimeType.startsWith("image/")
    }
    // Unknown and newer content types fail closed; they are not deletion proof.
    return type in knownNonGalleryContentTypes
}

internal fun JSONArray.messages(): List<JSONObject> = buildList<JSONObject> {
    for (index in 0 until length()) {
        val message = optJSONObject(index)
            ?: throw IllegalArgumentException("TDLib returned a malformed message entry.")
        add(message)
    }
}
