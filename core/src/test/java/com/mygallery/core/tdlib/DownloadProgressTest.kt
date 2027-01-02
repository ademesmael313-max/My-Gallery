package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadProgressTest {
    @Test
    fun `progress is bounded and handles unknown sizes`() {
        assertEquals(0f, normalizedDownloadProgress(0L, 0L))
        assertEquals(0f, normalizedDownloadProgress(-10L, 100L))
        assertEquals(0f, normalizedDownloadProgress(10L, -100L))
        assertEquals(0.25f, normalizedDownloadProgress(25L, 100L))
        assertEquals(1f, normalizedDownloadProgress(150L, 100L))
        assertEquals(1f, normalizedDownloadProgress(0L, 0L, completed = true))
    }
}
