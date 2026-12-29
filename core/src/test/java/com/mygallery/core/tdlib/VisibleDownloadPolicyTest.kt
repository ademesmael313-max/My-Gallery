package com.mygallery.core.tdlib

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
