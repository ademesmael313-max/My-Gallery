package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoMetadataTest {
    @Test
    fun `video metadata survives entity domain round trips`() {
        val entity = MediaItemEntity(
            id = "-100123:52",
            chatId = -100123,
            messageId = 52,
            takenAt = 1_767_225_600_000L,
            width = 1920,
            height = 1080,
            localPath = "/tmp/channel.mp4",
            remoteUniqueId = "video-unique",
            remoteFileId = "video-remote",
            tdlibFileId = 9,
            mimeType = "video/mp4",
            byteCount = 123456L,
            kind = MediaKind.VIDEO,
            downloadState = DownloadState.DOWNLOADED,
            duration = 93L,
            supportsStreaming = true,
        )

        val item = entity.toMediaItem()
        assertEquals(93L, item.duration)
        assertTrue(item.supportsStreaming)
        assertEquals(MediaKind.VIDEO, item.kind)

        val restored = item.toEntity()
        assertEquals(93L, restored.duration)
        assertTrue(restored.supportsStreaming)
        assertEquals(entity, restored)
    }

    @Test
    fun `refresh retains unknown video metadata without carrying it to photos`() {
        val previous = MediaItemEntity(
            id = "-100123:52",
            chatId = -100123,
            messageId = 52,
            takenAt = 1_767_225_600_000L,
            width = 1920,
            height = 1080,
            localPath = null,
            remoteUniqueId = "video-unique",
            remoteFileId = "video-remote",
            tdlibFileId = 9,
            mimeType = "video/mp4",
            byteCount = 123456L,
            kind = MediaKind.VIDEO,
            downloadState = DownloadState.NOT_DOWNLOADED,
            duration = 93L,
            supportsStreaming = true,
        )
        val refreshed = previous.copy(duration = 0L, supportsStreaming = false)
            .withPreservedDownload(previous)
        assertEquals(93L, refreshed.duration)
        assertTrue(refreshed.supportsStreaming)

        val photo = refreshed.copy(kind = MediaKind.PHOTO, duration = 93L, supportsStreaming = true)
            .withPreservedDownload(refreshed)
        assertEquals(0L, photo.duration)
        assertFalse(photo.supportsStreaming)
    }
}
