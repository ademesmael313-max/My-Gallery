package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaItemProgressiveTest {
    @Test
    fun `maps all progressive image sources to the domain`() {
        val entity = entity().copy(
            minithumbnail = "bWluaQ==",
            minithumbnailWidth = 20,
            minithumbnailHeight = 10,
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteUniqueId = "thumb-remote",
            thumbnailFileId = 22,
            thumbnailWidth = 320,
            thumbnailHeight = 240,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )

        val item = entity.toMediaItem()

        assertEquals("bWluaQ==", item.minithumbnail)
        assertEquals(20, item.minithumbnailWidth)
        assertEquals(10, item.minithumbnailHeight)
        assertEquals("/tmp/thumb.jpg", item.thumbnailPath)
        assertEquals("thumb-remote", item.thumbnailRemoteUniqueId)
        assertEquals(22, item.thumbnailFileId)
        assertEquals(320, item.thumbnailWidth)
        assertEquals(240, item.thumbnailHeight)
        assertEquals(DownloadState.DOWNLOADED, item.thumbnailDownloadState)
    }

    @Test
    fun `preserves thumbnail when refreshed message omits its metadata`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteUniqueId = "thumb-remote",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            caption = "Edited",
            thumbnailPath = null,
            thumbnailRemoteUniqueId = "",
            thumbnailFileId = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertEquals("/tmp/thumb.jpg", preserved.thumbnailPath)
        assertEquals(22, preserved.thumbnailFileId)
        assertEquals("thumb-remote", preserved.thumbnailRemoteUniqueId)
        assertEquals(DownloadState.DOWNLOADED, preserved.thumbnailDownloadState)
    }

    @Test
    fun `preserves full identity and path when refreshed metadata is omitted`() {
        val previous = entity()
        val refreshed = previous.copy(
            localPath = null,
            remoteUniqueId = "",
            tdlibFileId = 0,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertEquals("/tmp/full.jpg", preserved.localPath)
        assertEquals(7, preserved.tdlibFileId)
        assertEquals("full-remote", preserved.remoteUniqueId)
        assertEquals(DownloadState.DOWNLOADED, preserved.downloadState)
    }

    @Test
    fun `does not carry an old thumbnail to a different full file`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/old-thumb.jpg",
            thumbnailRemoteUniqueId = "old-thumb-remote",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            localPath = null,
            remoteUniqueId = "new-full-remote",
            tdlibFileId = 99,
            downloadState = DownloadState.NOT_DOWNLOADED,
            thumbnailPath = null,
            thumbnailRemoteUniqueId = "",
            thumbnailFileId = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertNull(preserved.thumbnailPath)
        assertEquals(0, preserved.thumbnailFileId)
        assertEquals("", preserved.thumbnailRemoteUniqueId)
    }

    @Test
    fun `does not preserve a full image under a different file identity`() {
        val previous = entity().copy(
            localPath = "/tmp/full.jpg",
            downloadState = DownloadState.DOWNLOADED,
        )
        val replacement = previous.copy(
            localPath = null,
            remoteUniqueId = "different-remote",
            tdlibFileId = 99,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = replacement.withPreservedDownload(previous)

        assertNull(preserved.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, preserved.downloadState)
    }

    @Test
    fun `changed identities do not retain stale preview metadata`() {
        val previous = entity().copy(
            minithumbnail = "b2xk",
            minithumbnailWidth = 20,
            minithumbnailHeight = 10,
            thumbnailPath = "/tmp/old-thumb.jpg",
            thumbnailRemoteUniqueId = "old-thumb-remote",
            thumbnailFileId = 22,
            thumbnailWidth = 320,
            thumbnailHeight = 240,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            localPath = null,
            remoteUniqueId = "new-full-remote",
            tdlibFileId = 99,
            downloadState = DownloadState.NOT_DOWNLOADED,
            minithumbnail = "",
            minithumbnailWidth = 0,
            minithumbnailHeight = 0,
            thumbnailPath = null,
            thumbnailRemoteUniqueId = "new-thumb-remote",
            thumbnailFileId = 99,
            thumbnailWidth = 0,
            thumbnailHeight = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = refreshed.withPreservedDownload(previous)

        assertEquals("", merged.minithumbnail)
        assertEquals(0, merged.minithumbnailWidth)
        assertEquals(0, merged.minithumbnailHeight)
        assertEquals(0, merged.thumbnailWidth)
        assertEquals(0, merged.thumbnailHeight)
    }

    @Test
    fun `omitted thumbnail can be cleared without treating it as a rotation`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteUniqueId = "thumb-remote",
            thumbnailRemoteFileId = "thumb-old",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            thumbnailPath = null,
            thumbnailRemoteUniqueId = "",
            thumbnailRemoteFileId = "",
            thumbnailFileId = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = refreshed.withPreservedDownload(previous, preserveMissingIdentity = false)
        assertNull(merged.thumbnailPath)
        assertEquals("", merged.thumbnailRemoteFileId)
        assertEquals(0, merged.thumbnailFileId)
    }

    @Test
    fun `verified thumbnail remote id rotation preserves only the exact row`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteUniqueId = "thumb-remote",
            thumbnailRemoteFileId = "thumb-old",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            thumbnailPath = null,
            thumbnailRemoteFileId = "thumb-new",
            thumbnailFileId = 23,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = refreshed.withPreservedDownload(previous)
        assertEquals("thumb-new", merged.thumbnailRemoteFileId)
        assertEquals("/tmp/thumb.jpg", merged.thumbnailPath)

        val differentRow = refreshed.copy(id = "-100123:43", messageId = 43)
        assertTrue(
            runCatching { differentRow.withPreservedDownload(previous) }
                .exceptionOrNull() is IllegalArgumentException,
        )
        val differentUnique = refreshed.copy(thumbnailRemoteUniqueId = "other-thumb")
        assertTrue(
            runCatching { differentUnique.withPreservedDownload(previous) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `native album id is retained only when a refresh omits it`() {
        val previous = entity().copy(albumId = 10L)

        assertEquals(10L, previous.copy(albumId = 0L).withPreservedDownload(previous).albumId)
        assertEquals(20L, previous.copy(albumId = 20L).withPreservedDownload(previous).albumId)
        assertEquals(
            0L,
            previous.copy(
                albumId = 0L,
                remoteUniqueId = "different-full",
                tdlibFileId = 70,
                localPath = null,
                downloadState = DownloadState.NOT_DOWNLOADED,
            ).withPreservedDownload(previous).albumId,
        )
    }

    private fun entity() = MediaItemEntity(
        id = "-100123:42",
        chatId = -100123,
        messageId = 42,
        takenAt = 1_767_225_600_000L,
        width = 1080,
        height = 1920,
        localPath = "/tmp/full.jpg",
        remoteUniqueId = "full-remote",
        tdlibFileId = 7,
        mimeType = "image/jpeg",
        byteCount = 2_048,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.DOWNLOADED,
    )
}
