package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSearchTest {
    @Test
    fun `suggestions use indexed dog and receipt terms and exclude hidden photos`() {
        val dog = photo(
            id = "dog",
            smartLabels = listOf("Dog 0.98"),
            smartText = "A receipt total 12.50",
        )
        val receipt = photo(
            id = "receipt",
            smartLabels = listOf("receipt 0.91"),
            smartText = "TOTAL 12.50",
        )
        val locked = photo(
            id = "locked",
            smartLabels = listOf("private-label"),
            smartText = "private text",
        ).copy(isLocked = true)
        val trashed = photo(
            id = "trashed",
            smartLabels = listOf("deleted-label"),
        ).copy(trashedAt = 123L)

        val suggestions = suggestedSearches(listOf(dog, receipt, locked, trashed))

        assertTrue(suggestions.any {
            it.request.query == "dog" && it.request.filter == SearchFilter.LABELS
        })
        assertTrue(suggestions.any {
            it.request.query == "receipt" &&
                (it.request.filter == SearchFilter.LABELS || it.request.filter == SearchFilter.OCR)
        })
        assertFalse(suggestions.any { it.request.query.contains("private") })
        assertFalse(suggestions.any { it.request.query.contains("deleted") })
        assertTrue(suggestions.any { it.request.filter == SearchFilter.CAPTION })
        assertTrue(suggestions.any { it.request.filter == SearchFilter.FILE_NAME })
    }

    @Test
    fun `suggestions respect visibility and limit`() {
        val visible = photo(id = "visible", smartLabels = listOf("dog"))
        val locked = photo(id = "locked", smartLabels = listOf("secret")).copy(isLocked = true)

        assertTrue(suggestedSearches(listOf(locked), limit = 6).isEmpty())
        assertTrue(suggestedSearches(listOf(visible), limit = 0).isEmpty())
        assertTrue(suggestedSearches(listOf(visible), limit = 2).size <= 2)
        assertFalse(suggestedSearches(listOf(visible, locked)).any {
            it.request.query == "secret"
        })
    }

    @Test
    fun `search requests normalize whitespace and filters have stable ids`() {
        val request = SearchRequest(
            query = "  dog  ",
            date = " 2026-12-29 ",
            month = " 2026-12 ",
            filter = SearchFilter.OCR,
        ).normalized()

        assertEquals("dog", request.query)
        assertEquals("2026-12-29", request.date)
        assertEquals("2026-12", request.month)
        assertEquals(SearchFilter.OCR, request.filter)
        assertEquals(SearchFilter.ALL, SearchFilter.fromId("not-a-filter"))
        assertEquals("file", SearchFilter.FILE_NAME.id)
    }

    private fun photo(
        id: String,
        smartLabels: List<String> = emptyList(),
        smartText: String = "",
    ) = MediaItem(
        id = id,
        chatId = -100123,
        messageId = id.hashCode().toLong(),
        takenAt = 1_767_225_600_000L,
        width = 100,
        height = 100,
        localPath = null,
        remoteUniqueId = id,
        tdlibFileId = 1,
        mimeType = "image/jpeg",
        byteCount = 100,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
        smartLabels = smartLabels,
        smartText = smartText,
    )
}
