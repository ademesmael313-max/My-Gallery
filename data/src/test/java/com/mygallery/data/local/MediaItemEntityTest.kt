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
            remoteUniqueId = "unique-7",
            remoteFileId = "remote-7",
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
            thumbnailRemoteUniqueId = "thumb-unique-7",
            thumbnailRemoteFileId = "thumb-remote-7",
        )

        val item = entity.toMediaItem()

        assertEquals(entity.id, item.id)
        assertEquals(entity.chatId, item.chatId)
        assertEquals(entity.messageId, item.messageId)
        assertEquals(entity.takenAt, item.takenAt)
        assertEquals(entity.width, item.width)
        assertEquals(entity.height, item.height)
        assertEquals(entity.localPath, item.localPath)
        assertEquals(entity.remoteUniqueId, item.remoteUniqueId)
        assertEquals(entity.remoteFileId, item.remoteFileId)
        assertEquals(entity.thumbnailRemoteUniqueId, item.thumbnailRemoteUniqueId)
        assertEquals(entity.thumbnailRemoteFileId, item.thumbnailRemoteFileId)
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
            remoteUniqueId = "unique-8",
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
            remoteUniqueId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val edited = previous.copy(caption = "Edited", localPath = null, downloadState = DownloadState.NOT_DOWNLOADED)
        assertEquals("/tmp/photo.jpg", edited.withPreservedDownload(previous).localPath)

        val replacement = edited.copy(remoteUniqueId = "unique-8", tdlibFileId = 8)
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
            remoteUniqueId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 2_048,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val indexed = legacy.copy(
            localPath = null,
            remoteUniqueId = "unique-7",
            tdlibFileId = 7,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = indexed.withPreservedDownload(legacy)

        assertNull(merged.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals("unique-7", merged.remoteUniqueId)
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
            remoteUniqueId = "7",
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
            remoteUniqueId = "",
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        assertNull(nativeOnly.withPreservedDownload(legacy).localPath)

        val blankRemote = legacy.copy(
            remoteUniqueId = "",
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val previousBlankRemote = legacy.copy(remoteUniqueId = "")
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
            remoteUniqueId = "unique-old",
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
            remoteUniqueId = "unique-new",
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
            remoteUniqueId = "unique-7",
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
    fun `verified sync backfills remote id and reconciles a changed remote id`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/photo.jpg",
            remoteUniqueId = "unique-7",
            remoteFileId = "",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val incoming = previous.copy(
            remoteFileId = "remote-7",
            tdlibFileId = 70,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val backfilled = incoming.withPreservedDownload(previous)
        assertEquals("remote-7", backfilled.remoteFileId)
        assertEquals("/tmp/photo.jpg", backfilled.localPath)
        val differentRowBackfill = incoming.copy(id = "-100123:43", messageId = 43)
        assertTrue(
            runCatching { differentRowBackfill.withPreservedDownload(previous) }
                .exceptionOrNull() is IllegalArgumentException,
        )

        val known = previous.copy(remoteFileId = "remote-old")
        val changed = known.copy(
            remoteFileId = "remote-new",
            tdlibFileId = 71,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val reconciled = changed.withPreservedDownload(known)
        assertEquals("remote-new", reconciled.remoteFileId)
        assertEquals(71, reconciled.tdlibFileId)
        assertEquals("/tmp/photo.jpg", reconciled.localPath)
        assertEquals("remote-old", known.remoteFileId)

        val differentUnique = changed.copy(remoteUniqueId = "unique-other")
        val error = runCatching { differentUnique.withPreservedDownload(known) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)

        val differentRow = changed.copy(id = "-100123:43", messageId = 43)
        val rowError = runCatching { differentRow.withPreservedDownload(known) }.exceptionOrNull()
        assertTrue(rowError is IllegalArgumentException)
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
            remoteUniqueId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.FAILED,
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteUniqueId = "thumb-7",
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
            remoteUniqueId = "old-full",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            thumbnailPath = "/tmp/old-thumb.jpg",
            thumbnailRemoteUniqueId = "old-thumb",
            thumbnailFileId = 6,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val incoming = previous.copy(
            remoteUniqueId = "new-full",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
            thumbnailRemoteUniqueId = "new-thumb",
            thumbnailPath = null,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = incoming.withPreservedDownload(previous)

        assertNull(merged.localPath)
        assertNull(merged.thumbnailPath)

        val omittedFull = previous.copy(
            remoteUniqueId = "",
            tdlibFileId = 0,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )
        val withoutFull = omittedFull.withPreservedDownload(
            previous,
            preserveMissingIdentity = false,
        )
        assertEquals(0, withoutFull.tdlibFileId)
        assertEquals("", withoutFull.remoteUniqueId)
        assertNull(withoutFull.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, withoutFull.downloadState)

        val missingRemote = previous.copy(
            remoteUniqueId = "",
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
            thumbnailRemoteUniqueId = "",
            thumbnailPath = null,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )
        val withoutThumbnail = omittedThumbnail.withPreservedDownload(
            previous,
            preserveMissingIdentity = false,
        )
        assertEquals(0, withoutThumbnail.thumbnailFileId)
        assertEquals("", withoutThumbnail.thumbnailRemoteUniqueId)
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
            remoteUniqueId = "unique-7",
            tdlibFileId = 7,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val incoming = previous.copy(
            remoteUniqueId = "",
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = incoming.withPreservedDownload(previous)

        assertNull(merged.localPath)
        assertEquals("", merged.remoteUniqueId)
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
            remoteUniqueId = "7",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val replacement = legacy.copy(
            remoteUniqueId = "unique-8",
            tdlibFileId = 8,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = replacement.withPreservedDownload(legacy)

        assertNull(merged.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals(8, merged.tdlibFileId)
        assertEquals("unique-8", merged.remoteUniqueId)
    }

    @Test
    fun `numeric looking unique ids remain opaque matching keys`() {
        val previous = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/photo.jpg",
            remoteUniqueId = "7",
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
        assertEquals("/tmp/photo.jpg", refreshed.withPreservedDownload(previous).localPath)

        val changed = refreshed.copy(remoteUniqueId = "different-unique", tdlibFileId = 71)
        assertNull(changed.withPreservedDownload(previous).localPath)
    }

    @Test
    fun `legacy numeric value cannot revive bytes for a verified same-digit identity`() {
        val legacy = MediaItemEntity(
            id = "-100123:42",
            chatId = -100123,
            messageId = 42,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/legacy.jpg",
            remoteUniqueId = "7",
            remoteFileId = "",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
        )
        val verified = legacy.copy(
            remoteFileId = "remote-7",
            tdlibFileId = 7,
            localPath = null,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = verified.withPreservedDownload(legacy)

        assertNull(merged.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, merged.downloadState)
        assertEquals("remote-7", merged.remoteFileId)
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
            remoteUniqueId = "unique-7",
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

    @Test
    fun `local and portable writes reject channel shaped rows`() {
        val local = MediaItemEntity(
            id = "local:1",
            chatId = -100123,
            messageId = -1L,
            takenAt = 1_000L,
            width = 100,
            height = 100,
            localPath = "/tmp/edited.jpg",
            remoteUniqueId = "",
            tdlibFileId = 0,
            mimeType = "image/jpeg",
            byteCount = 100L,
            kind = MediaKind.PHOTO,
            downloadState = DownloadState.DOWNLOADED,
            isLocalCopy = true,
        )
        local.requireLocalCopyShape()
        val portable = local.copy(id = "portable:1", chatId = 0L, messageId = -2L)
        portable.requirePortableRestoreShape()

        assertTrue(
            runCatching { local.copy(messageId = 1_048_576L).requireLocalCopyShape() }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { portable.copy(chatId = -100123).requirePortableRestoreShape() }
                .exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching { portable.copy(tdlibFileId = 7).requirePortableRestoreShape() }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }
}
