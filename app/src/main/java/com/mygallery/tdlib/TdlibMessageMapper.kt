package com.mygallery.tdlib

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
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
            fileName = media.fileName,
            isCompressedPhoto = content.optString("@type", "") == "messagePhoto",
            albumId = message.optLong("media_album_id", 0L),
            editDate = message.optLong("edit_date", 0L) * 1_000L,
            minithumbnail = mini?.optString("data", "").orEmpty(),
            minithumbnailWidth = mini?.optInt("width", 0) ?: 0,
            minithumbnailHeight = mini?.optInt("height", 0) ?: 0,
            thumbnailPath = thumbnailDownloadedPath,
            thumbnailRemoteFileId = thumbnailFile?.optJSONObject("remote")
                ?.optString("unique_id", "").orEmpty(),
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
                val candidate = sizes.optJSONObject(index) ?: continue
                val file = candidate.optJSONObject("photo") ?: continue
                add(
                    PhotoSize(
                        file = file,
                        width = candidate.optInt("width", 0),
                        height = candidate.optInt("height", 0),
                    ),
                )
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
        val thumbnailFile = thumbnail?.optJSONObject("file")
        return Media(
            file = document.optJSONObject("document") ?: return null,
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

internal fun JSONArray.messages(): List<JSONObject> = buildList<JSONObject> {
    for (index in 0 until length()) {
        optJSONObject(index)?.let { add(it) }
    }
}
