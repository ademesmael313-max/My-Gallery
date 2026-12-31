package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaItemEntityTest {
    @Test
    fun `maps every indexed field to the domain model`() {
        val entity = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1920,
            localPath = "/data/user/0/com.mygallery/files/media/42.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            caption = "A caption",
            albumId = 99,
            editDate = 1_767_225_700_000,
            isFavorite = true,
            isLocked = true,
            trashedAt = 1_767_225_800_000,
            isLocalCopy = true,
        )

        val item = entity.toMediaItem()

        assertEquals(entity.id, item.id)
        assertEquals(entity.chatId, item.chatId)
        assertEquals(entity.messageId, item.messageId)
        assertEquals(entity.takenAt, item.takenAt)
        assertEquals(entity.width, item.width)
        assertEquals(entity.height, item.height)
        assertEquals(entity.localPath, item.localPath)
        assertEquals(entity.remoteFileId, item.remoteFileId)
        assertEquals(entity.tdlibFileId, item.tdlibFileId)
        assertEquals(entity.mimeType, item.mimeType)
        assertEquals(entity.byteCount, item.byteCount)
        assertEquals(entity.kind, item.kind)
        assertEquals(entity.downloadState, item.downloadState)
        assertEquals(entity.caption, item.caption)
        assertEquals(entity.albumId, item.albumId)
        assertEquals(entity.editDate, item.editDate)
        assertTrue(item.isFavorite)
        assertTrue(item.isLocked)
        assertEquals(entity.trashedAt, item.trashedAt)
        assertTrue(item.isLocalCopy)
    }

    @Test
    fun `keeps an indexed item when its local file is not downloaded`() {
        val entity = MediaItemEntity(
            id = "-100123:43",
            chatId = -100123,
            messageId = 43,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1080,
            localPath = null,
            remoteFileId = "unique-8",
            tdlibFileId = 8,
            mimeType = "image/jpeg",
            byteCount = 1_024,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val item = entity.toMediaItem()

        assertNull(item.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, item.downloadState)
    }

    @Test
    fun `preserves a download only for the same remote file`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1920,
            localPath = "/tmp/photo.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val edited = previous.copy(caption = "Edited", localPath = null, downloadState = DownloadState.NOT_DOWNLOADED)
        assertEquals("/tmp/photo.jpg", edited.withPreservedDownload(previous).localPath)

        val replacement = edited.copy(remoteFileId = "unique-8", tdlibFileId = 8)
        assertNull(replacement.withPreservedDownload(previous).localPath)
    }

    @Test
    fun `does not preserve a legacy download on an unverified persistent identity`() {
        val legacy = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1920,
            localPath = "/tmp/legacy.jpg",
            remoteFileId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val indexed = legacy.copy(
            localPath = null,
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = indexed.withPreservedDownload(legacy)

        assertNull(merged.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals("unique-7", merged.remoteFileId)
        assertEquals(7, merged.tdlibFileId)
    }

    @Test
    fun `only exact v1 numeric identity or an omitted identity preserves a legacy download`() {
        val legacy = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/legacy.jpg",
            remoteFileId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val sameV1 = legacy.copy(
            caption = "Updated",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val preserved = sameV1.withPreservedDownload(legacy)
        assertEquals("/tmp/legacy.jpg", preserved.localPath)
        assertEquals(DownloadState.DOWNLOADED, preserved.downloadState)

        val nativeOnly = legacy.copy(
            remoteFileId = "",
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        assertNull(nativeOnly.withPreservedDownload(legacy).localPath)

        val blankRemote = legacy.copy(
            remoteFileId = "",
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val previousBlankRemote = legacy.copy(remoteFileId = "")
        assertNull(blankRemote.withPreservedDownload(previousBlankRemote).localPath)
    }

    @Test
    fun `changed remote file invalidates the previous smart index`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1920,
            localPath = "/tmp/old.jpg",
            remoteFileId = "unique-old",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            fileName = "old.jpg",
            smartLabels = "dog",
            smartText = "old receipt",
            smartIndexedAt = 123L,
            smartStatus = "INDEXED",
        )
        val incoming = previous.copy(
            localPath = null,
            remoteFileId = "unique-new",
            tdlibFileId = 8,
            downloadState = DownloadState.NOT_DOWNLOADED,
            fileName = "",
            isCompressedPhoto = true,
            smartLabels = "",
            smartText = "",
            smartIndexedAt = 0L,
            smartStatus = "PENDING",
        )

        val merged = incoming.withPreservedDownload(previous)

        assertEquals("", merged.smartLabels)
        assertEquals("", merged.smartText)
        assertEquals(0L, merged.smartIndexedAt)
        assertEquals("PENDING", merged.smartStatus)
        assertEquals("", merged.fileName)
        assertTrue(merged.isCompressedPhoto)
    }

    @Test
    fun `TDLib refresh preserves favorite lock and trash decisions`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_767_225_600_000,
            width = 1080,
            height = 1920,
            localPath = "/tmp/photo.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            isFavorite = true,
            isLocked = true,
            trashedAt = 123L,
            isLocalCopy = true,
            albumId = 99L,
        )
        val refreshed = previous.copy(
            caption = "Updated remotely",
            albumId = 0L,
            isFavorite = false,
            isLocked = false,
            trashedAt = 0L,
            isLocalCopy = false,
        )

        val merged = refreshed.withPreservedDownload(previous)

        assertTrue(merged.isFavorite)
        assertTrue(merged.isLocked)
        assertEquals(123L, merged.trashedAt)
        assertTrue(merged.isLocalCopy)
        assertEquals(99L, merged.albumId)
        assertEquals("Updated remotely", merged.caption)
    }

    @Test
    fun `enum converters round trip`() {
        val converters = MediaTypeConverters()

        assertEquals(
            MediaKind.VIDEO,
            converters.mediaKindFromString(converters.mediaKindToString(MediaKind.VIDEO)),
        )
        assertEquals(
            DownloadState.FAILED,
            converters.downloadStateFromString(
                converters.downloadStateToString(DownloadState.FAILED),
            ),
        )
    }

    @Test
    fun `refreshed identity clears failures without discarding local state`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/photo.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.FAILED,
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteFileId = "thumb-7",
            thumbnailFileId = 6,
            thumbnailDownloadState = DownloadState.FAILED,
            isFavorite = true,
            isLocked = true,
            trashedAt = 123L,
        )
        val refreshed = previous.copy(
            tdlibFileId = 70,
            thumbnailFileId = 60,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
            thumbnailPath = null,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
            isFavorite = false,
            isLocked = false,
            trashedAt = 0L,
        )

        val merged = refreshed.withPreservedDownload(previous, clearFailedDownloadStates = true)

        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.thumbnailDownloadState)
        assertEquals("/tmp/photo.jpg", merged.localPath)
        assertEquals("/tmp/thumb.jpg", merged.thumbnailPath)
        assertTrue(merged.isFavorite)
        assertTrue(merged.isLocked)
        assertEquals(123L, merged.trashedAt)
    }

    @Test
    fun `identity refresh rejects changed and omitted file identities`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/old-full.jpg",
            remoteFileId = "old-full",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            thumbnailPath = "/tmp/old-thumb.jpg",
            thumbnailRemoteFileId = "old-thumb",
            thumbnailFileId = 6,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val incoming = previous.copy(
            remoteFileId = "new-full",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
            thumbnailRemoteFileId = "new-thumb",
            thumbnailPath = null,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = incoming.withPreservedDownload(previous)

        assertNull(merged.localPath)
        assertNull(merged.thumbnailPath)

        val omittedFull = previous.copy(
            remoteFileId = "",
            tdlibFileId = 0,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val withoutFull = omittedFull.withPreservedDownload(
            previous,
            preserveMissingIdentity = false,
        )
        assertEquals(0, withoutFull.tdlibFileId)
        assertEquals("", withoutFull.remoteFileId)
        assertNull(withoutFull.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, withoutFull.downloadState)

        val missingRemote = previous.copy(
            remoteFileId = "",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val rejectedMissingRemote = missingRemote.withPreservedDownload(
            previous,
            preserveMissingIdentity = false,
        )
        assertNull(rejectedMissingRemote.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, rejectedMissingRemote.downloadState)

        val omittedThumbnail = previous.copy(
            thumbnailFileId = 0,
            thumbnailRemoteFileId = "",
            thumbnailPath = null,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )
        val withoutThumbnail = omittedThumbnail.withPreservedDownload(
            previous,
            preserveMissingIdentity = false,
        )
        assertEquals(0, withoutThumbnail.thumbnailFileId)
        assertEquals("", withoutThumbnail.thumbnailRemoteFileId)
        assertNull(withoutThumbnail.thumbnailPath)
    }

    @Test
    fun `a partial identity cannot revive a known persistent download`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/photo.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val incoming = previous.copy(
            remoteFileId = "",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = incoming.withPreservedDownload(previous)

        assertNull(merged.localPath)
        assertEquals("", merged.remoteFileId)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
    }

    @Test
    fun `legacy numeric compatibility requires the same native file id`() {
        val legacy = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/legacy.jpg",
            remoteFileId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val replacement = legacy.copy(
            remoteFileId = "unique-8",
            tdlibFileId = 8,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = replacement.withPreservedDownload(legacy)

        assertNull(merged.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals(8, merged.tdlibFileId)
        assertEquals("unique-8", merged.remoteFileId)
    }

    @Test
    fun `numeric remote ids require a verified persistent native identity`() {
        val legacy = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/legacy.jpg",
            remoteFileId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val sameNativeButNotVerified = legacy.copy(
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        assertNull(sameNativeButNotVerified.withPreservedDownload(legacy).localPath)

        val persistent = legacy.copy(
            tdlibFileId = 7,
            localPath = "/tmp/photo.jpg",
        )
        val refreshed = persistent.copy(
            tdlibFileId = 70,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        assertEquals("/tmp/photo.jpg", refreshed.withPreservedDownload(persistent).localPath)
    }

    @Test
    fun `persistent identity allows a verified native id refresh`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/photo.jpg",
            remoteFileId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            tdlibFileId = 70,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = refreshed.withPreservedDownload(previous)

        assertEquals(70, merged.tdlibFileId)
        assertEquals("/tmp/photo.jpg", merged.localPath)
        assertEquals(DownloadState.DOWNLOADED, merged.downloadState)
    }
}
