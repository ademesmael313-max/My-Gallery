package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRecoveryTest {
    private fun serverId(value: Long): Long = value shl 20

    @Test
    fun interruptedSyncResumesSavedCursorWithoutRepeatingIt() {
        val requested = mutableSetOf<Long>()
        val indexed = mutableListOf<Long>()
        var cursor = serverId(80L) // Persisted by the previous interrupted run.
        var guard = 0

        while (requested.add(cursor) && guard++ < 4) {
            val (messages, nextCursor) = when (cursor) {
                serverId(80L) -> listOf(serverId(70L), serverId(60L)) to serverId(60L)
                serverId(60L) -> listOf(serverId(50L)) to 0L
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

        assertEquals(listOf(serverId(80L), serverId(60L)), requested.toList())
        assertEquals(
            listOf(serverId(70L), serverId(60L), serverId(50L)),
            indexed,
        )
        assertEquals(0L, cursor)
        assertTrue(requested.size == 2)
    }

    @Test
    fun repeatedCursorFailsInsteadOfCompleting() {
        val error = runCatching {
            resolveHistoryCursor(
                nextFromMessageId = serverId(100L),
                messageCount = 1,
                cursorAlreadyRequested = true,
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }
}
