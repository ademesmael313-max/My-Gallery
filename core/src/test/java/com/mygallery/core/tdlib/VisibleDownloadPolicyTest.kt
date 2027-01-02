package com.mygallery.core.tdlib

import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test

class VisibleDownloadPolicyTest {
    @Test
    fun `only visible full and thumbnail file ids remain in the window`() {
        val previous = setOf(1, 2, 3, 4)
        val next = listOf(
            VisibleMediaDownload(mediaId = "a", fullFileId = 2, thumbnailFileId = 5),
            VisibleMediaDownload(mediaId = "b", fullFileId = 0, thumbnailFileId = 6),
        )

        assertEquals(setOf(2, 5, 6), visibleFileIds(next))
        assertEquals(setOf(1, 3, 4), offscreenFileIds(previous, next))
    }

    @Test
    fun `video scrolling window contains only thumbnail ids`() {
        val video = VisibleMediaDownload(
            mediaId = "video",
            fullFileId = 20,
            thumbnailFileId = 21,
            kind = MediaKind.VIDEO,
        )
        val photo = VisibleMediaDownload(
            mediaId = "photo",
            fullFileId = 22,
            thumbnailFileId = 23,
        )

        assertEquals(setOf(21, 22, 23), visibleFileIds(listOf(video, photo)))
        assertEquals(setOf(20), offscreenFileIds(setOf(20, 21, 22, 23), listOf(video, photo)))
    }

    @Test
    fun `ambiguous numeric file owners are excluded without hiding shared variants of one row`() {
        val items = listOf(
            VisibleMediaDownload(mediaId = "a", fullFileId = 7, thumbnailFileId = 7),
            VisibleMediaDownload(mediaId = "b", fullFileId = 7, thumbnailFileId = 8),
            VisibleMediaDownload(mediaId = "c", fullFileId = 9, thumbnailFileId = 10),
        )

        assertEquals(listOf(items[2]), withoutAmbiguousFileIds(items))
        assertEquals(listOf(items[0]), withoutAmbiguousFileIds(listOf(items[0])))
    }

    @Test
    fun `conflicting duplicate media ids are excluded and identical duplicates collapse`() {
        val original = VisibleMediaDownload(mediaId = "a", fullFileId = 7, thumbnailFileId = 8)
        val conflicting = original.copy(fullFileId = 9)
        val other = VisibleMediaDownload(mediaId = "b", fullFileId = 10, thumbnailFileId = 11)

        assertEquals(listOf(other), withoutAmbiguousFileIds(listOf(original, conflicting, other)))
        assertEquals(
            listOf(original, other),
            withoutAmbiguousFileIds(listOf(original, original, other)),
        )
    }

    @Test
    fun `priority follows visible order and remains positive`() {
        assertEquals(32, thumbnailDownloadPriority(0))
        assertEquals(31, thumbnailDownloadPriority(1))
        assertEquals(16, fullDownloadPriority(0))
        assertEquals(1, fullDownloadPriority(100))
        assertEquals(1, thumbnailDownloadPriority(1000))
        assertEquals(32, thumbnailDownloadPriority(-1))
        assertEquals(16, fullDownloadPriority(-1))
    }
}
