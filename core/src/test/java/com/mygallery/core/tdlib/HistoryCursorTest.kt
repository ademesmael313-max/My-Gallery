package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCursorTest {
    @Test
    fun `continues after a short nonempty page`() {
        val position = resolveHistoryCursor(nextFromMessageId = 80L, messageCount = 1)

        assertFalse(position.complete)
        assertEquals(80L, position.nextFromMessageId)
    }

    @Test
    fun `finishes on a zero cursor`() {
        val position = resolveHistoryCursor(nextFromMessageId = 0L, messageCount = 1)

        assertTrue(position.complete)
        assertEquals(0L, position.nextFromMessageId)
    }

    @Test
    fun `follows a new cursor even when the page is empty`() {
        val position = resolveHistoryCursor(nextFromMessageId = 80L, messageCount = 0)

        assertFalse(position.complete)
        assertEquals(80L, position.nextFromMessageId)
    }

    @Test
    fun `finishes after indexing a response with an already requested cursor`() {
        val position = resolveHistoryCursor(
            nextFromMessageId = 100L,
            messageCount = 1,
            cursorAlreadyRequested = true,
        )

        assertTrue(position.complete)
        assertEquals(0L, position.nextFromMessageId)
    }

    @Test
    fun `does not assume that a larger opaque cursor is invalid`() {
        val position = resolveHistoryCursor(nextFromMessageId = 120L, messageCount = 1)

        assertFalse(position.complete)
        assertEquals(120L, position.nextFromMessageId)
    }

    @Test
    fun `starts from the newest message without a saved cursor`() {
        val position = resolveHistoryCursor(nextFromMessageId = 100L, messageCount = 50)

        assertFalse(position.complete)
        assertEquals(100L, position.nextFromMessageId)
    }
}
