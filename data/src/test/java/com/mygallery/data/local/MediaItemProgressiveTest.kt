package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaItemProgressiveTest {
    @Test
    fun `maps all progressive image sources to the domain`() {
        val entity = entity().copy(
            minithumbnail = "bWluaQ==",
            minithumbnailWidth = 20,
            minithumbnailHeight = 10,
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteFileId = "thumb-remote",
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
        assertEquals("thumb-remote", item.thumbnailRemoteFileId)
        assertEquals(22, item.thumbnailFileId)
        assertEquals(320, item.thumbnailWidth)
        assertEquals(240, item.thumbnailHeight)
        assertEquals(DownloadState.DOWNLOADED, item.thumbnailDownloadState)
    }

    @Test
    fun `preserves thumbnail when refreshed message omits its metadata`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/thumb.jpg",
            thumbnailRemoteFileId = "thumb-remote",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            caption = "Edited",
            thumbnailPath = null,
            thumbnailRemoteFileId = "",
            thumbnailFileId = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertEquals("/tmp/thumb.jpg", preserved.thumbnailPath)
        assertEquals(22, preserved.thumbnailFileId)
        assertEquals("thumb-remote", preserved.thumbnailRemoteFileId)
        assertEquals(DownloadState.DOWNLOADED, preserved.thumbnailDownloadState)
    }

    @Test
    fun `preserves full identity and path when refreshed metadata is omitted`() {
        val previous = entity()
        val refreshed = previous.copy(
            localPath = null,
            remoteFileId = "",
            tdlibFileId = 0,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertEquals("/tmp/full.jpg", preserved.localPath)
        assertEquals(7, preserved.tdlibFileId)
        assertEquals("full-remote", preserved.remoteFileId)
        assertEquals(DownloadState.DOWNLOADED, preserved.downloadState)
    }

    @Test
    fun `does not carry an old thumbnail to a different full file`() {
        val previous = entity().copy(
            thumbnailPath = "/tmp/old-thumb.jpg",
            thumbnailRemoteFileId = "old-thumb-remote",
            thumbnailFileId = 22,
            thumbnailDownloadState = DownloadState.DOWNLOADED,
        )
        val refreshed = previous.copy(
            localPath = null,
            remoteFileId = "new-full-remote",
            tdlibFileId = 99,
            downloadState = DownloadState.NOT_DOWNLOADED,
            thumbnailPath = null,
            thumbnailRemoteFileId = "",
            thumbnailFileId = 0,
            thumbnailDownloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = refreshed.withPreservedDownload(previous)

        assertNull(preserved.thumbnailPath)
        assertEquals(0, preserved.thumbnailFileId)
        assertEquals("", preserved.thumbnailRemoteFileId)
    }

    @Test
    fun `does not preserve a full image under a different file identity`() {
        val previous = entity().copy(
            localPath = "/tmp/full.jpg",
            downloadState = DownloadState.DOWNLOADED,
        )
        val replacement = previous.copy(
            localPath = null,
            remoteFileId = "different-remote",
            tdlibFileId = 99,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val preserved = replacement.withPreservedDownload(previous)

        assertNull(preserved.localPath)
        assertEquals(DownloadState.NOT_DOWNLOADED, preserved.downloadState)
    }

    private fun entity() = MediaItemEntity(
        id = "-100123:42",
        chatId = -100123,
        messageId = 42,
        takenAt = 1_767_225_600_000L,
        width = 1080,
        height = 1920,
        localPath = "/tmp/full.jpg",
        remoteFileId = "full-remote",
        tdlibFileId = 7,
        mimeType = "image/jpeg",
        byteCount = 2_048,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.DOWNLOADED,
    )
}
