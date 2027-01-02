package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TdlibFileRangeTest {
    @Test
    fun `ready prefix must cover the whole requested interval`() {
        val range = resolveTdlibFileRange(
            path = "/tmp/video",
            requestedOffset = 100L,
            requestedLimit = 50L,
            downloadOffset = 0L,
            downloadedPrefixSize = 200L,
            reportedSize = 1_000L,
            localFileLength = 200L,
            completed = false,
        )
        assertEquals(100L, range?.offset)
        assertEquals(50L, range?.readyBytes)
        assertEquals(1_000L, range?.fileSize)

        assertNull(range(
            requestedOffset = 100L,
            requestedLimit = 50L,
            downloadedPrefixSize = 120L,
        ))
        assertNull(range(requestedOffset = 100L, downloadedOffset = 101L))
        assertNull(range(localFileLength = 100L))
    }

    @Test
    fun `known EOF is empty and a position past EOF is rejected`() {
        val eof = resolveTdlibFileRange(
            path = "/tmp/video",
            requestedOffset = 1_000L,
            requestedLimit = 50L,
            downloadOffset = 900L,
            downloadedPrefixSize = 100L,
            reportedSize = 1_000L,
            localFileLength = 1_000L,
            completed = false,
        )
        assertEquals(0L, eof?.readyBytes)
        assertEquals(1_000L, eof?.fileSize)
        assertNull(range(requestedOffset = 1_001L))
    }

    @Test
    fun `range is clamped to known EOF and handles counter overflow`() {
        val clamped = resolveTdlibFileRange(
            path = "/tmp/video",
            requestedOffset = 900L,
            requestedLimit = 200L,
            downloadOffset = 800L,
            downloadedPrefixSize = 200L,
            reportedSize = 1_000L,
            localFileLength = 1_000L,
            completed = false,
        )
        assertEquals(100L, clamped?.readyBytes)

        val overflow = resolveTdlibFileRange(
            path = "/tmp/video",
            requestedOffset = Long.MAX_VALUE - 10L,
            requestedLimit = 100L,
            downloadOffset = 0L,
            downloadedPrefixSize = Long.MAX_VALUE,
            reportedSize = 0L,
            localFileLength = Long.MAX_VALUE,
            completed = false,
        )
        assertEquals(10L, overflow?.readyBytes)
    }

    private fun range(
        requestedOffset: Long = 100L,
        requestedLimit: Long = 50L,
        downloadedOffset: Long = 0L,
        downloadedPrefixSize: Long = 200L,
        localFileLength: Long = 200L,
    ) = resolveTdlibFileRange(
        path = "/tmp/video",
        requestedOffset = requestedOffset,
        requestedLimit = requestedLimit,
        downloadOffset = downloadedOffset,
        downloadedPrefixSize = downloadedPrefixSize,
        reportedSize = 1_000L,
        localFileLength = localFileLength,
        completed = false,
    )
}
