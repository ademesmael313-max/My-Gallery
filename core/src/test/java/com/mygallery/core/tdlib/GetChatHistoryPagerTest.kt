package com.mygallery.core.tdlib

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GetChatHistoryPagerTest {
    private fun serverId(value: Long): Long = value shl 20

    @Test
    fun `short pages continue from exclusive anchors`() = runBlocking {
        val requested = mutableListOf<Long>()
        val indexed = mutableListOf<List<Long>>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                when (cursor) {
                    0L -> listOf(serverId(100L), serverId(80L))
                    serverId(80L) -> listOf(serverId(70L), serverId(60L))
                    serverId(60L) -> listOf(serverId(50L))
                    serverId(50L) -> emptyList()
                    else -> error("Unexpected cursor $cursor")
                }
            },
            messageId = { it },
            onPage = { indexed += it },
        )

        assertEquals(listOf(0L, serverId(80L), serverId(60L), serverId(50L)), requested)
        assertEquals(
            listOf(
                listOf(serverId(100L), serverId(80L)),
                listOf(serverId(70L), serverId(60L)),
                listOf(serverId(50L)),
            ),
            indexed,
        )
    }

    @Test
    fun `an empty page finishes without another request`() = runBlocking {
        val requested = mutableListOf<Long>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                if (cursor == 0L) listOf(serverId(100L), serverId(80L)) else emptyList()
            },
            messageId = { it },
            onPage = {},
        )

        assertEquals(listOf(0L, serverId(80L)), requested)
    }

    @Test
    fun `a repeated cursor fails before indexing the malformed page`() = runBlocking {
        val requested = mutableListOf<Long>()
        val indexed = mutableListOf<List<Long>>()
        val error = runCatching {
            paginateGetChatHistory(
                fetchPage = { cursor ->
                    requested += cursor
                    if (cursor == 0L) listOf(serverId(100L), serverId(80L))
                    else listOf(serverId(80L))
                },
                messageId = { it },
                onPage = { indexed += it },
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertEquals(listOf(0L, serverId(80L)), requested)
        assertEquals(listOf(listOf(serverId(100L), serverId(80L))), indexed)
    }

    @Test
    fun `an unaligned response cursor is normalized at the next request`() = runBlocking {
        val requested = mutableListOf<Long>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                if (cursor == 0L) listOf(serverId(100L) + 1L, serverId(80L) + 1L)
                else emptyList()
            },
            messageId = { it },
            onPage = {},
        )

        assertEquals(listOf(0L, serverId(81L)), requested)
    }

    @Test
    fun `a malformed nonfinal message id fails before indexing the page`() = runBlocking {
        val indexed = mutableListOf<List<Long>>()
        val error = runCatching {
            paginateGetChatHistory(
                fetchPage = { listOf(serverId(100L), -1L) },
                messageId = { it },
                onPage = { indexed += it },
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(indexed.isEmpty())
    }

    @Test
    fun `the page limit fails instead of returning a partial history`() = runBlocking {
        var requests = 0
        val error = runCatching {
            paginateGetChatHistory(
                fetchPage = { cursor ->
                    requests++
                    val first = if (cursor == 0L) serverId(100L) else cursor
                    val second = if (cursor == 0L) serverId(80L) else serverId(70L)
                    listOf(first, second)
                },
                messageId = { it },
                onPage = {},
                maxPages = 2,
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertEquals(2, requests)
    }
}
