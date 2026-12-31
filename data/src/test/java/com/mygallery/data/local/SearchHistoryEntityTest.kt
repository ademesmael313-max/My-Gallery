package com.mygallery.data.local

import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.RecentSearch
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.SearchRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryEntityTest {
    @Test
    fun `recent search round trip preserves the complete request`() {
        val recent = RecentSearch(
            id = 42L,
            request = SearchRequest(
                query = "receipt",
                date = "2026-12-29",
                month = "2026-12",
                filter = SearchFilter.OCR,
            ),
            createdAt = 1_767_225_600_000L,
        )

        val entity = recent.toSearchHistoryEntity()

        assertEquals(recent, entity.toRecentSearch())
        assertEquals("ocr", entity.category)
        assertEquals(42L, entity.id)
    }

    @Test
    fun `smart retry fields survive entity mapping`() {
        val entity = mediaEntity().copy(
            smartLabels = "dog\nreceipt 0.91",
            smartText = "TOTAL 12.50",
            smartStatus = "FAILED",
            smartAttempts = 2,
            smartNextAttemptAt = 5_000L,
            smartError = "model timeout",
        )

        val item = entity.toMediaItem()

        assertEquals(listOf("dog", "receipt 0.91"), item.smartLabels)
        assertEquals("TOTAL 12.50", item.smartText)
        assertEquals("FAILED", item.smartStatus)
        assertEquals(2, item.smartAttempts)
        assertEquals(5_000L, item.smartNextAttemptAt)
        assertEquals("model timeout", item.smartError)
        assertEquals(entity, item.toEntity())
    }

    @Test
    fun `changed file identity clears smart results and retry state`() {
        val previous = mediaEntity().copy(
            remoteUniqueId = "unique-old",
            tdlibFileId = 7,
            smartLabels = "dog",
            smartText = "receipt",
            smartIndexedAt = 123L,
            smartStatus = "INDEXED",
            smartAttempts = 2,
            smartNextAttemptAt = 5_000L,
            smartError = "old error",
        )
        val incoming = previous.copy(
            localPath = null,
            remoteUniqueId = "unique-new",
            tdlibFileId = 8,
            downloadState = DownloadState.NOT_DOWNLOADED,
        )

        val merged = incoming.withPreservedDownload(previous)

        assertEquals("", merged.smartLabels)
        assertEquals("", merged.smartText)
        assertEquals(0L, merged.smartIndexedAt)
        assertEquals("PENDING", merged.smartStatus)
        assertEquals(0, merged.smartAttempts)
        assertEquals(0L, merged.smartNextAttemptAt)
        assertEquals("", merged.smartError)
    }

    @Test
    fun `ordinary TDLib refresh preserves durable smart retry state`() {
        val previous = mediaEntity().copy(
            smartLabels = "dog",
            smartText = "receipt",
            smartIndexedAt = 123L,
            smartStatus = "FAILED",
            smartAttempts = 2,
            smartNextAttemptAt = 5_000L,
            smartError = "model timeout",
        )
        val refreshed = previous.copy(
            caption = "Updated caption",
            smartLabels = "",
            smartText = "",
            smartIndexedAt = 0L,
            smartStatus = "PENDING",
            smartAttempts = 0,
            smartNextAttemptAt = 0L,
            smartError = "",
        )

        val merged = refreshed.withPreservedDownload(previous)

        assertEquals("Updated caption", merged.caption)
        assertEquals("dog", merged.smartLabels)
        assertEquals("receipt", merged.smartText)
        assertEquals(123L, merged.smartIndexedAt)
        assertEquals("FAILED", merged.smartStatus)
        assertEquals(2, merged.smartAttempts)
        assertEquals(5_000L, merged.smartNextAttemptAt)
        assertEquals("model timeout", merged.smartError)
    }

    private fun mediaEntity() = MediaItemEntity(
        id = "-100123:42",
        chatId = -100123,
        messageId = 42L,
        takenAt = 1_767_225_600_000L,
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
}
