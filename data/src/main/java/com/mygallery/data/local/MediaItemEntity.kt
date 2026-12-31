package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.tdlib.isLegacyNumericRemoteFileIdentity
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity

@Entity(
    tableName = "media_items",
    indices = [
        Index(value = ["taken_at"]),
        Index(value = ["chat_id", "message_id"], unique = true),
        Index(value = ["remote_file_id"]),
        Index(value = ["thumbnail_file_id"]),
        Index(value = ["thumbnail_remote_file_id"]),
        Index(value = ["album_id"]),
    ],
)
data class MediaItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val width: Int,
    val height: Int,
    @ColumnInfo(name = "local_path") val localPath: String?,
    @ColumnInfo(name = "remote_file_id") val remoteFileId: String,
    @ColumnInfo(name = "tdlib_file_id") val tdlibFileId: Int,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "byte_count") val byteCount: Long,
    val kind: MediaKind,
    @ColumnInfo(name = "download_state") val downloadState: DownloadState,
    val caption: String = "",
    @ColumnInfo(name = "album_id") val albumId: Long = 0,
    @ColumnInfo(name = "edit_date") val editDate: Long = 0,
    @ColumnInfo(defaultValue = "''") val minithumbnail: String = "",
    @ColumnInfo(name = "minithumbnail_width", defaultValue = "0") val minithumbnailWidth: Int = 0,
    @ColumnInfo(name = "minithumbnail_height", defaultValue = "0") val minithumbnailHeight: Int = 0,
    @ColumnInfo(name = "thumbnail_path") val thumbnailPath: String? = null,
    @ColumnInfo(name = "thumbnail_remote_file_id", defaultValue = "''")
    val thumbnailRemoteFileId: String = "",
    @ColumnInfo(name = "thumbnail_file_id", defaultValue = "0") val thumbnailFileId: Int = 0,
    @ColumnInfo(name = "thumbnail_width", defaultValue = "0") val thumbnailWidth: Int = 0,
    @ColumnInfo(name = "thumbnail_height", defaultValue = "0") val thumbnailHeight: Int = 0,
    @ColumnInfo(name = "thumbnail_download_state", defaultValue = "'NOT_DOWNLOADED'")
    val thumbnailDownloadState: DownloadState = DownloadState.NOT_DOWNLOADED,
    @ColumnInfo(name = "file_name", defaultValue = "''") val fileName: String = "",
    @ColumnInfo(name = "is_compressed_photo", defaultValue = "0")
    val isCompressedPhoto: Boolean = false,
    @ColumnInfo(name = "is_favorite", defaultValue = "0") val isFavorite: Boolean = false,
    @ColumnInfo(name = "is_locked", defaultValue = "0") val isLocked: Boolean = false,
    @ColumnInfo(name = "trashed_at", defaultValue = "0") val trashedAt: Long = 0L,
    @ColumnInfo(name = "is_local_copy", defaultValue = "0") val isLocalCopy: Boolean = false,
    /** Newline-separated labels keep the data module independent of a JSON library. */
    @ColumnInfo(name = "smart_labels", defaultValue = "''") val smartLabels: String = "",
    @ColumnInfo(name = "smart_text", defaultValue = "''") val smartText: String = "",
    @ColumnInfo(name = "smart_indexed_at", defaultValue = "0") val smartIndexedAt: Long = 0L,
    @ColumnInfo(name = "smart_status", defaultValue = "'PENDING'") val smartStatus: String = "PENDING",
    @ColumnInfo(name = "smart_attempts", defaultValue = "0") val smartAttempts: Int = 0,
    @ColumnInfo(name = "smart_next_attempt_at", defaultValue = "0")
    val smartNextAttemptAt: Long = 0L,
    @ColumnInfo(name = "smart_error", defaultValue = "''") val smartError: String = "",
    @ColumnInfo(name = "capsule_until", defaultValue = "0") val capsuleUntil: Long = 0L,
)

/** One verified full or thumbnail download update, keyed by stable row and remote identity. */
data class MediaDownloadUpdate(
    val itemId: String,
    val remoteFileId: String,
    val fileId: Int,
    val path: String?,
    val state: DownloadState,
    val width: Int = 0,
    val height: Int = 0,
)

fun MediaItemEntity.toMediaItem(): MediaItem = MediaItem(
    id = id,
    chatId = chatId,
    messageId = messageId,
    takenAt = takenAt,
    width = width,
    height = height,
    localPath = localPath,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    mimeType = mimeType,
    byteCount = byteCount,
    kind = kind,
    downloadState = downloadState,
    caption = caption,
    albumId = albumId,
    editDate = editDate,
    minithumbnail = minithumbnail,
    minithumbnailWidth = minithumbnailWidth,
    minithumbnailHeight = minithumbnailHeight,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailWidth = thumbnailWidth,
    thumbnailHeight = thumbnailHeight,
    thumbnailDownloadState = thumbnailDownloadState,
    fileName = fileName,
    isCompressedPhoto = isCompressedPhoto,
    isFavorite = isFavorite,
    isLocked = isLocked,
    trashedAt = trashedAt,
    isLocalCopy = isLocalCopy,
    smartLabels = smartLabels.split('\n').map { it.trim() }.filter { it.isNotEmpty() },
    smartText = smartText,
    smartIndexedAt = smartIndexedAt,
    smartStatus = smartStatus,
    smartAttempts = smartAttempts,
    smartNextAttemptAt = smartNextAttemptAt,
    smartError = smartError,
    capsuleUntil = capsuleUntil,
)

/** Compares portable-owned state while allowing smart-index bookkeeping to advance locally. */
internal fun MediaItemEntity.isSamePortableRestore(other: MediaItemEntity): Boolean =
    withoutSmartIndexState() == other.withoutSmartIndexState()

private fun MediaItemEntity.withoutSmartIndexState(): MediaItemEntity = copy(
    smartLabels = "",
    smartText = "",
    smartIndexedAt = 0L,
    smartStatus = "",
    smartAttempts = 0,
    smartNextAttemptAt = 0L,
    smartError = "",
)

fun MediaItem.toEntity(): MediaItemEntity = MediaItemEntity(
    id = id,
    chatId = chatId,
    messageId = messageId,
    takenAt = takenAt,
    width = width,
    height = height,
    localPath = localPath,
    remoteFileId = remoteFileId,
    tdlibFileId = tdlibFileId,
    mimeType = mimeType,
    byteCount = byteCount,
    kind = kind,
    downloadState = downloadState,
    caption = caption,
    albumId = albumId,
    editDate = editDate,
    minithumbnail = minithumbnail,
    minithumbnailWidth = minithumbnailWidth,
    minithumbnailHeight = minithumbnailHeight,
    thumbnailPath = thumbnailPath,
    thumbnailRemoteFileId = thumbnailRemoteFileId,
    thumbnailFileId = thumbnailFileId,
    thumbnailWidth = thumbnailWidth,
    thumbnailHeight = thumbnailHeight,
    thumbnailDownloadState = thumbnailDownloadState,
    fileName = fileName,
    isCompressedPhoto = isCompressedPhoto,
    isFavorite = isFavorite,
    isLocked = isLocked,
    trashedAt = trashedAt,
    isLocalCopy = isLocalCopy,
    smartLabels = smartLabels.joinToString("\n"),
    smartText = smartText,
    smartIndexedAt = smartIndexedAt,
    smartStatus = smartStatus,
    smartAttempts = smartAttempts,
    smartNextAttemptAt = smartNextAttemptAt,
    smartError = smartError,
    capsuleUntil = capsuleUntil,
)

/**
 * Exact pre-request row snapshot used by download refreshes. A missing row is represented only by
 * [expectedRowMissing]; every field of an existing row is required, including zero and blank IDs.
 * When [expectedRowSnapshot] is supplied, the complete entity is compared so concurrent metadata,
 * path, and download-state changes also invalidate a stale refresh.
 */
internal fun MediaItemEntity?.matchesExpectedRowSnapshot(
    expectedRowMissing: Boolean,
    expectedRowItemId: String?,
    expectedRowFullFileId: Int?,
    expectedRowFullRemoteFileId: String?,
    expectedRowThumbnailFileId: Int?,
    expectedRowThumbnailRemoteFileId: String?,
    expectedRowSnapshot: MediaItemEntity? = null,
): Boolean {
    if (expectedRowSnapshot != null) return this == expectedRowSnapshot
    if (expectedRowMissing) {
        return this == null && expectedRowItemId == null && expectedRowFullFileId == null &&
            expectedRowFullRemoteFileId == null && expectedRowThumbnailFileId == null &&
            expectedRowThumbnailRemoteFileId == null
    }
    if (this == null || expectedRowItemId == null || expectedRowFullFileId == null ||
        expectedRowFullRemoteFileId == null || expectedRowThumbnailFileId == null ||
        expectedRowThumbnailRemoteFileId == null
    ) return false
    return id == expectedRowItemId && tdlibFileId == expectedRowFullFileId &&
        remoteFileId == expectedRowFullRemoteFileId &&
        thumbnailFileId == expectedRowThumbnailFileId &&
        thumbnailRemoteFileId == expectedRowThumbnailRemoteFileId
}

/** Preserve each cached source independently when a fresh TDLib message is indexed. */
internal fun MediaItemEntity.withPreservedDownload(
    previous: MediaItemEntity?,
    clearFailedDownloadStates: Boolean = false,
    preserveMissingIdentity: Boolean = true,
): MediaItemEntity {
    if (previous == null) return this
    val hasIncomingFullIdentity = tdlibFileId != 0 || remoteFileId.isNotEmpty() ||
        !preserveMissingIdentity
    val effectiveFullFileId = if (hasIncomingFullIdentity) tdlibFileId else previous.tdlibFileId
    val effectiveRemoteFileId = if (hasIncomingFullIdentity) remoteFileId else previous.remoteFileId
    fun persistentRemote(nativeFileId: Int, remoteFileId: String): Boolean =
        isPersistentRemoteFileIdentity(nativeFileId, remoteFileId)

    fun sameRemoteIdentity(
        previousNativeFileId: Int,
        previousRemoteFileId: String,
        incomingNativeFileId: Int,
        incomingRemoteFileId: String,
    ): Boolean {
        if (previousRemoteFileId.isEmpty() || incomingRemoteFileId.isEmpty()) return false
        if (previousRemoteFileId == incomingRemoteFileId &&
            persistentRemote(previousNativeFileId, previousRemoteFileId) &&
            persistentRemote(incomingNativeFileId, incomingRemoteFileId)
        ) return true
        // Only an exact v1-to-v1 numeric identity is compatible without a persistent remote ID.
        // A native file ID is process-local and must never be used to join two different remotes.
        return preserveMissingIdentity &&
            isLegacyNumericRemoteFileIdentity(previousNativeFileId, previousRemoteFileId) &&
            isLegacyNumericRemoteFileIdentity(incomingNativeFileId, incomingRemoteFileId) &&
            previousRemoteFileId == incomingRemoteFileId
    }

    val sameFullFile = when {
        // An entirely omitted identity is metadata-only in the compatibility merge. Strict
        // refresh callers disable this branch and therefore cannot revive a stale path.
        !hasIncomingFullIdentity -> true
        sameRemoteIdentity(
            previous.tdlibFileId,
            previous.remoteFileId,
            effectiveFullFileId,
            effectiveRemoteFileId,
        ) -> true
        else -> false
    }
    val fullFileChanged = hasIncomingFullIdentity && !sameFullFile
    val resetSmartIndex = fullFileChanged
    val hasIncomingThumbnailIdentity = thumbnailFileId != 0 || thumbnailRemoteFileId.isNotEmpty() ||
        !preserveMissingIdentity
    val effectiveThumbnailFileId = if (hasIncomingThumbnailIdentity || fullFileChanged) {
        thumbnailFileId
    } else {
        previous.thumbnailFileId
    }
    val effectiveThumbnailRemoteId = if (hasIncomingThumbnailIdentity || fullFileChanged) {
        thumbnailRemoteFileId
    } else {
        previous.thumbnailRemoteFileId
    }
    val thumbnailIdentityRequired = hasIncomingThumbnailIdentity || fullFileChanged
    val sameThumbnail = when {
        !thumbnailIdentityRequired -> true
        sameRemoteIdentity(
            previous.thumbnailFileId,
            previous.thumbnailRemoteFileId,
            effectiveThumbnailFileId,
            effectiveThumbnailRemoteId,
        ) -> true
        else -> false
    }

    return copy(
        tdlibFileId = effectiveFullFileId,
        remoteFileId = effectiveRemoteFileId,
        localPath = if (sameFullFile && localPath == null) previous.localPath else localPath,
        downloadState = when {
            clearFailedDownloadStates && previous.downloadState == DownloadState.FAILED &&
                downloadState == DownloadState.NOT_DOWNLOADED -> DownloadState.NOT_DOWNLOADED
            sameFullFile && localPath == null -> previous.downloadState
            else -> downloadState
        },
        thumbnailPath = if (sameThumbnail && thumbnailPath == null) {
            previous.thumbnailPath
        } else {
            thumbnailPath
        },
        thumbnailDownloadState = when {
            clearFailedDownloadStates && previous.thumbnailDownloadState == DownloadState.FAILED &&
                thumbnailDownloadState == DownloadState.NOT_DOWNLOADED -> DownloadState.NOT_DOWNLOADED
            sameThumbnail && thumbnailPath == null -> previous.thumbnailDownloadState
            else -> thumbnailDownloadState
        },
        minithumbnail = if (fullFileChanged) minithumbnail else minithumbnail.ifEmpty { previous.minithumbnail },
        minithumbnailWidth = if (fullFileChanged || minithumbnailWidth != 0) {
            minithumbnailWidth
        } else {
            previous.minithumbnailWidth
        },
        minithumbnailHeight = if (fullFileChanged || minithumbnailHeight != 0) {
            minithumbnailHeight
        } else {
            previous.minithumbnailHeight
        },
        thumbnailWidth = if (!sameThumbnail || thumbnailWidth != 0) {
            thumbnailWidth
        } else {
            previous.thumbnailWidth
        },
        thumbnailHeight = if (!sameThumbnail || thumbnailHeight != 0) {
            thumbnailHeight
        } else {
            previous.thumbnailHeight
        },
        thumbnailFileId = effectiveThumbnailFileId,
        thumbnailRemoteFileId = effectiveThumbnailRemoteId,
        fileName = if (resetSmartIndex) fileName else fileName.ifEmpty { previous.fileName },
        // Library decisions and on-device indexes belong to the local user, not TDLib updates.
        // Native album membership comes from TDLib; retain it only when a refresh omits it.
        // Custom album memberships are stored separately by stable row ID in CustomAlbumStore.
        albumId = if (!fullFileChanged && albumId == 0L) previous.albumId else albumId,
        isFavorite = previous.isFavorite,
        isLocked = previous.isLocked,
        trashedAt = previous.trashedAt,
        capsuleUntil = previous.capsuleUntil,
        isLocalCopy = isLocalCopy || previous.isLocalCopy,
        smartLabels = when {
            resetSmartIndex -> ""
            smartStatus == "PENDING" -> previous.smartLabels
            else -> smartLabels
        },
        smartText = when {
            resetSmartIndex -> ""
            smartStatus == "PENDING" -> previous.smartText
            else -> smartText
        },
        smartIndexedAt = when {
            resetSmartIndex -> 0L
            smartStatus == "PENDING" -> previous.smartIndexedAt
            else -> smartIndexedAt
        },
        smartStatus = when {
            resetSmartIndex -> "PENDING"
            smartStatus == "PENDING" -> previous.smartStatus
            else -> smartStatus
        },
        smartAttempts = when {
            resetSmartIndex -> 0
            smartStatus == "PENDING" -> previous.smartAttempts
            else -> smartAttempts
        },
        smartNextAttemptAt = when {
            resetSmartIndex -> 0L
            smartStatus == "PENDING" -> previous.smartNextAttemptAt
            else -> smartNextAttemptAt
        },
        smartError = when {
            resetSmartIndex -> ""
            smartStatus == "PENDING" -> previous.smartError
            else -> smartError
        },
    )
}
