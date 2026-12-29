package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIndexPolicyTest {
    @Test
    fun `pending and interrupted rows resume while attempts remain`() {
        assertTrue(shouldAttemptSmartIndex("PENDING", attempts = 0, nextAttemptAt = 0L, now = 100L))
        assertTrue(shouldAttemptSmartIndex("INDEXING", attempts = 1, nextAttemptAt = 0L, now = 100L))
        assertFalse(shouldAttemptSmartIndex("INDEXING", attempts = SMART_INDEX_MAX_ATTEMPTS, nextAttemptAt = 0L, now = 100L))
    }

    @Test
    fun `failed rows wait for their durable retry time`() {
        val retryAt = 5_000L
        assertFalse(shouldAttemptSmartIndex("FAILED", 1, retryAt, now = retryAt - 1L))
        assertTrue(shouldAttemptSmartIndex("FAILED", 1, retryAt, now = retryAt))
        assertFalse(shouldAttemptSmartIndex("FAILED", SMART_INDEX_MAX_ATTEMPTS, 0L, now = retryAt))
        assertFalse(shouldAttemptSmartIndex("SKIPPED", 0, 0L, now = retryAt))
        assertFalse(shouldAttemptSmartIndex("INDEXED", 0, 0L, now = retryAt))
    }

    @Test
    fun `retry backoff is bounded and deterministic`() {
        assertEquals(30_000L, smartIndexRetryDelay(1))
        assertEquals(300_000L, smartIndexRetryDelay(2))
        assertEquals(900_000L, smartIndexRetryDelay(3))
        assertEquals(900_000L, smartIndexRetryDelay(99))
        assertEquals(30_000L, smartIndexRetryDelay(0))
    }
}
