package com.mygallery.tdlib

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import com.mygallery.data.local.MediaItemEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Maps the pinned TDLib JSON objects without depending on generated TdApi classes. */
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

        return MediaItemEntity(
            id = "$chatId:$messageId",
            chatId = chatId,
            messageId = messageId,
            takenAt = message.optLong("date", 0L) * 1_000L,
            width = media.width,
            height = media.height,
            localPath = downloadedPath,
            remoteFileId = remote.optString("unique_id", ""),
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
            albumId = message.optLong("media_album_id", 0L),
            editDate = message.optLong("edit_date", 0L) * 1_000L,
        )
    }

    private fun photoMedia(photo: JSONObject?): Media? {
        val sizes = photo?.optJSONArray("sizes") ?: return null
        var selected: JSONObject? = null
        var selectedArea = -1L
        var selectedSize = -1L
        for (index in 0 until sizes.length()) {
            val candidate = sizes.optJSONObject(index) ?: continue
            val file = candidate.optJSONObject("photo") ?: continue
            val area = candidate.optInt("width", 0).toLong() * candidate.optInt("height", 0).toLong()
            val size = file.optLong("size", 0L)
            if (area > selectedArea || area == selectedArea && size > selectedSize) {
                selected = candidate
                selectedArea = area
                selectedSize = size
            }
        }
        val size = selected ?: return null
        return Media(
            file = size.optJSONObject("photo") ?: return null,
            width = size.optInt("width", 0),
            height = size.optInt("height", 0),
            mimeType = "image/jpeg",
        )
    }

    private fun imageDocumentMedia(document: JSONObject?): Media? {
        document ?: return null
        val mimeType = document.optString("mime_type", "").lowercase(Locale.ROOT)
        if (!mimeType.startsWith("image/")) return null
        val thumbnail = document.optJSONObject("thumbnail")
        return Media(
            file = document.optJSONObject("document") ?: return null,
            // Document has no full-size dimension fields in v1.8.72. Thumbnail dimensions
            // are the only dimensions supplied before the image is decoded after download.
            width = thumbnail?.optInt("width", 0) ?: 0,
            height = thumbnail?.optInt("height", 0) ?: 0,
            mimeType = mimeType,
        )
    }

    private data class Media(
        val file: JSONObject,
        val width: Int,
        val height: Int,
        val mimeType: String,
    )
}

internal fun JSONArray.messages(): List<JSONObject> = buildList<JSONObject> {
    for (index in 0 until length()) {
        optJSONObject(index)?.let { add(it) }
    }
}
