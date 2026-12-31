package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HistoryCursorTest {
    private fun serverId(value: Long): Long = value shl 20

    @Test
    fun `continues after a short nonempty page`() {
        val position = resolveHistoryCursor(nextFromMessageId = serverId(80L), messageCount = 1)

        assertFalse(position.complete)
        assertEquals(serverId(80L), position.nextFromMessageId)
    }

    @Test
    fun `finishes on a zero cursor`() {
        val position = resolveHistoryCursor(nextFromMessageId = 0L, messageCount = 1)

        assertTrue(position.complete)
        assertEquals(0L, position.nextFromMessageId)
    }

    @Test
    fun `follows a new cursor even when the page is empty`() {
        val position = resolveHistoryCursor(nextFromMessageId = serverId(80L), messageCount = 0)

        assertFalse(position.complete)
        assertEquals(serverId(80L), position.nextFromMessageId)
    }

    @Test
    fun `a repeated cursor fails instead of accepting partial history`() {
        try {
            resolveHistoryCursor(
                nextFromMessageId = serverId(100L),
                messageCount = 1,
                cursorAlreadyRequested = true,
            )
            fail("A repeated nonzero cursor must not complete ordinary paging")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("did not advance"))
        }
    }

    @Test
    fun `does not assume that a larger opaque cursor is invalid`() {
        val position = resolveHistoryCursor(nextFromMessageId = serverId(120L), messageCount = 1)

        assertFalse(position.complete)
        assertEquals(serverId(120L), position.nextFromMessageId)
    }

    @Test
    fun `starts from the newest message without a saved cursor`() {
        val position = resolveHistoryCursor(nextFromMessageId = serverId(100L), messageCount = 50)

        assertFalse(position.complete)
        assertEquals(serverId(100L), position.nextFromMessageId)
    }

    @Test
    fun `normalizes an unaligned response cursor`() {
        val position = resolveHistoryCursor(nextFromMessageId = serverId(80L) + 1L, messageCount = 1)

        assertFalse(position.complete)
        assertEquals(serverId(81L), position.nextFromMessageId)
    }
}
