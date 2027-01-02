package com.mygallery.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class VideoPlaybackPolicyTest {
    @Test
    fun `only a complete original with the expected size is playable`() {
        val file = Files.createTempFile("gallery-video", ".mp4")
        try {
            Files.write(file, ByteArray(4))
            assertTrue(isCompleteVideoFile(video(byteCount = 4), file.toString()))
            assertFalse(isCompleteVideoFile(video(byteCount = 5), file.toString()))
            assertFalse(isCompleteVideoFile(video(byteCount = 0), null))

            Files.write(file, ByteArray(2))
            assertFalse(isCompleteVideoFile(video(byteCount = 4), file.toString()))
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `video actions reject photos placeholders and hidden rows`() {
        assertTrue(isVideoActionAllowed(video()))
        assertFalse(isVideoActionAllowed(video().copy(kind = MediaKind.PHOTO)))
        assertFalse(isVideoActionAllowed(video().copy(isPlaceholder = true)))
        assertFalse(isVideoActionAllowed(video().copy(isLocked = true)))
        assertFalse(isVideoActionAllowed(video().copy(trashedAt = 1L)))
        assertFalse(isVideoActionAllowed(video().copy(capsuleUntil = Long.MAX_VALUE)))
    }

    private fun video(byteCount: Long = 4L): MediaItem = MediaItem(
        id = "video-row",
        chatId = 1L,
        messageId = 2L,
        takenAt = 0L,
        width = 640,
        height = 360,
        localPath = null,
        remoteUniqueId = "unique-id",
        tdlibFileId = 3,
        mimeType = "video/mp4",
        byteCount = byteCount,
        kind = MediaKind.VIDEO,
        downloadState = DownloadState.DOWNLOADED,
    )
}
