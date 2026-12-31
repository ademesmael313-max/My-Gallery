package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class LibraryFeaturesTest {
    @Test
    fun `caption hashtags create automatic albums and ignore locked and trashed items`() {
        val visible = photo("visible", caption = "A dog #Dog and #receipt")
        val locked = photo("locked", caption = "#Dog").copy(isLocked = true)
        val trashed = photo("trashed", caption = "#Dog").copy(trashedAt = 123L)

        val albums = buildAlbums(listOf(visible, locked, trashed))

        assertEquals(listOf("#dog", "#receipt"), albums.map { it.title })
        assertTrue(albums.all { it.automatic })
        assertEquals(listOf("visible"), albums.first { it.title == "#dog" }.itemIds)
    }

    @Test
    fun `on this day excludes locked and trashed photos`() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 29, 12, 0, 0)
        }.timeInMillis
        val previousYear = Calendar.getInstance().apply {
            set(2025, Calendar.DECEMBER, 29, 12, 0, 0)
        }.timeInMillis
        val items = listOf(
            photo("match", takenAt = previousYear),
            photo("locked", takenAt = previousYear).copy(isLocked = true),
            photo("trashed", takenAt = previousYear).copy(trashedAt = now),
        )

        assertEquals(listOf("match"), onThisDayItems(items, now).map { it.id })
    }

    @Test
    fun `month range and memories use an exclusive next-month boundary`() {
        val range = monthDateRange(2026, Calendar.DECEMBER)
        val items = listOf(
            photo("start", takenAt = range.fromTime),
            photo("end", takenAt = range.toTime),
            photo("next", takenAt = range.toTime + 1L),
        )

        assertEquals(
            listOf("start", "end"),
            monthlyMemoryItems(items, 2026, Calendar.DECEMBER).map { it.id },
        )
    }

    @Test
    fun `trash recovery lasts exactly thirty days`() {
        val trashedAt = 1_000_000L
        assertTrue(isTrashRecoveryAvailable(trashedAt, trashExpiresAt(trashedAt) - 1L))
        assertFalse(isTrashRecoveryAvailable(trashedAt, trashExpiresAt(trashedAt)))
        assertEquals(trashedAt + TRASH_RECOVERY_MILLIS, trashExpiresAt(trashedAt))
    }

    @Test
    fun `edited copies must have a new identity and path`() {
        val source = photo("source").copy(localPath = "/tmp/source.jpg")
        val validCopy = source.copy(
            id = "local:new",
            messageId = -999L,
            localPath = "/tmp/edited.jpg",
            isLocalCopy = true,
        )

        assertTrue(isNewEditedCopy(source, validCopy))
        assertFalse(isNewEditedCopy(source, validCopy.copy(id = source.id)))
        assertFalse(isNewEditedCopy(source, validCopy.copy(messageId = source.messageId)))
        assertFalse(isNewEditedCopy(source, validCopy.copy(localPath = source.localPath)))
        assertFalse(isNewEditedCopy(source, validCopy.copy(isLocalCopy = false)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `photo edits reject an inverted crop`() {
        PhotoEdit(cropLeft = 0.8f, cropRight = 0.2f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `photo edits reject rotation outside quarter turns`() {
        PhotoEdit(rotationDegrees = 45f)
    }

    private fun photo(id: String, takenAt: Long = 1_767_225_600_000L, caption: String = "") = MediaItem(
        id = id,
        chatId = -100123,
        messageId = id.hashCode().toLong(),
        takenAt = takenAt,
        width = 100,
        height = 100,
        localPath = null,
        remoteUniqueId = id,
        tdlibFileId = 1,
        mimeType = "image/jpeg",
        byteCount = 100,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
        caption = caption,
    )
}
