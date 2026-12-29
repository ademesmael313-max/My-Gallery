package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRecoveryTest {
    @Test
    fun interruptedSyncResumesSavedCursorWithoutRepeatingIt() {
        val requested = mutableSetOf<Long>()
        val indexed = mutableListOf<Long>()
        var cursor = 80L // Persisted by the previous interrupted run.
        var guard = 0

        while (requested.add(cursor) && guard++ < 4) {
            val (messages, nextCursor) = when (cursor) {
                80L -> listOf(80L, 70L) to 70L
                70L -> listOf(70L) to 0L
                else -> error("Unexpected cursor $cursor")
            }
            indexed += messages
            val position = resolveHistoryCursor(
                nextFromMessageId = nextCursor,
                messageCount = messages.size,
                cursorAlreadyRequested = nextCursor in requested,
            )
            if (position.complete) {
                cursor = position.nextFromMessageId
                break
            }
            cursor = position.nextFromMessageId
        }

        assertEquals(listOf(80L, 70L), requested.toList())
        assertEquals(listOf(80L, 70L, 70L), indexed)
        assertEquals(0L, cursor)
        assertTrue(requested.size == 2)
    }

    @Test
    fun repeatedCursorFinishesInsteadOfLooping() {
        val requested = mutableSetOf(100L)
        val position = resolveHistoryCursor(
            nextFromMessageId = 100L,
            messageCount = 1,
            cursorAlreadyRequested = 100L in requested,
        )

        assertTrue(position.complete)
        assertEquals(0L, position.nextFromMessageId)
    }
}
