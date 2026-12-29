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
    fun `preserves a legacy download when v2 supplies a string unique id`() {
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

        val preserved = indexed.withPreservedDownload(legacy)

        assertEquals("/tmp/legacy.jpg", preserved.localPath)
        assertEquals(DownloadState.DOWNLOADED, preserved.downloadState)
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
        )
        val refreshed = previous.copy(
            caption = "Updated remotely",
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
}
