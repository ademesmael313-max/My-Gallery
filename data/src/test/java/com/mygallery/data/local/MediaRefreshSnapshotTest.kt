package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRefreshSnapshotTest {
    @Test
    fun `zero and blank identities are compared as snapshot values`() {
        val row = row()

        assertTrue(
            row.matchesExpectedRowSnapshot(
                expectedRowMissing = false,
                expectedRowItemId = row.id,
                expectedRowFullFileId = 0,
                expectedRowFullRemoteUniqueId = "",
                expectedRowFullRemoteFileId = "",
                expectedRowThumbnailFileId = 0,
                expectedRowThumbnailRemoteUniqueId = "",
                expectedRowThumbnailRemoteFileId = "",
            ),
        )
        assertFalse(
            row.copy(tdlibFileId = 1).matchesExpectedRowSnapshot(
                expectedRowMissing = false,
                expectedRowItemId = row.id,
                expectedRowFullFileId = 0,
                expectedRowFullRemoteUniqueId = "",
                expectedRowFullRemoteFileId = "",
                expectedRowThumbnailFileId = 0,
                expectedRowThumbnailRemoteUniqueId = "",
                expectedRowThumbnailRemoteFileId = "",
            ),
        )
        assertFalse(
            row.copy(thumbnailRemoteUniqueId = "changed").matchesExpectedRowSnapshot(
                expectedRowMissing = false,
                expectedRowItemId = row.id,
                expectedRowFullFileId = 0,
                expectedRowFullRemoteUniqueId = "",
                expectedRowFullRemoteFileId = "",
                expectedRowThumbnailFileId = 0,
                expectedRowThumbnailRemoteUniqueId = "",
                expectedRowThumbnailRemoteFileId = "",
            ),
        )
    }

    @Test
    fun `missing and deleted rows cannot satisfy an existing-row snapshot`() {
        val row = row()
        val missing: MediaItemEntity? = null

        assertTrue(
            missing.matchesExpectedRowSnapshot(
                expectedRowMissing = true,
                expectedRowItemId = null,
                expectedRowFullFileId = null,
                expectedRowFullRemoteUniqueId = null,
                expectedRowFullRemoteFileId = null,
                expectedRowThumbnailFileId = null,
                expectedRowThumbnailRemoteUniqueId = null,
                expectedRowThumbnailRemoteFileId = null,
            ),
        )
        assertFalse(
            row.matchesExpectedRowSnapshot(
                expectedRowMissing = true,
                expectedRowItemId = null,
                expectedRowFullFileId = null,
                expectedRowFullRemoteUniqueId = null,
                expectedRowFullRemoteFileId = null,
                expectedRowThumbnailFileId = null,
                expectedRowThumbnailRemoteUniqueId = null,
                expectedRowThumbnailRemoteFileId = null,
            ),
        )
        assertFalse(
            missing.matchesExpectedRowSnapshot(
                expectedRowMissing = false,
                expectedRowItemId = null,
                expectedRowFullFileId = null,
                expectedRowFullRemoteUniqueId = null,
                expectedRowFullRemoteFileId = null,
                expectedRowThumbnailFileId = null,
                expectedRowThumbnailRemoteUniqueId = null,
                expectedRowThumbnailRemoteFileId = null,
            ),
        )
        assertFalse(
            row.matchesExpectedRowSnapshot(
                expectedRowMissing = false,
                expectedRowItemId = row.id,
                expectedRowFullFileId = null,
                expectedRowFullRemoteUniqueId = "",
                expectedRowFullRemoteFileId = "",
                expectedRowThumbnailFileId = 0,
                expectedRowThumbnailRemoteUniqueId = "",
                expectedRowThumbnailRemoteFileId = "",
            ),
        )
    }

    @Test
    fun `complete row snapshots also reject path state and metadata changes`() {
        val row = row()
        val expected = row.copy(caption = "before", localPath = "/tmp/old.jpg")

        assertTrue(row.copy(caption = "before", localPath = "/tmp/old.jpg").matchesSnapshot(expected))
        assertFalse(row.copy(caption = "after", localPath = "/tmp/old.jpg").matchesSnapshot(expected))
        assertFalse(row.copy(caption = "before", localPath = "/tmp/new.jpg").matchesSnapshot(expected))
        assertFalse(row.copy(remoteFileId = "different").matchesSnapshot(row))
        assertFalse(row.copy(thumbnailRemoteFileId = "different").matchesSnapshot(row))
        assertFalse(
            row.copy(caption = "before", localPath = "/tmp/old.jpg", downloadState = DownloadState.FAILED)
                .matchesSnapshot(expected),
        )
    }

    private fun MediaItemEntity?.matchesSnapshot(expected: MediaItemEntity?): Boolean =
        matchesExpectedRowSnapshot(
            expectedRowMissing = expected == null,
            expectedRowItemId = expected?.id,
            expectedRowFullFileId = expected?.tdlibFileId,
            expectedRowFullRemoteUniqueId = expected?.remoteUniqueId,
            expectedRowFullRemoteFileId = expected?.remoteFileId,
            expectedRowThumbnailFileId = expected?.thumbnailFileId,
            expectedRowThumbnailRemoteUniqueId = expected?.thumbnailRemoteUniqueId,
            expectedRowThumbnailRemoteFileId = expected?.thumbnailRemoteFileId,
            expectedRowSnapshot = expected,
        )

    private fun row() = MediaItemEntity(
        id = "1:1",
        chatId = 1L,
        messageId = 1L,
        takenAt = 0L,
        width = 1,
        height = 1,
        localPath = null,
        remoteUniqueId = "",
        tdlibFileId = 0,
        mimeType = "image/jpeg",
        byteCount = 0L,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
        thumbnailFileId = 0,
        thumbnailRemoteUniqueId = "",
    )
}
