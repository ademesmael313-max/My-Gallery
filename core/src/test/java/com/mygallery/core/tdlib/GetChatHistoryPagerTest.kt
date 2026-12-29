package com.mygallery.core.tdlib

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GetChatHistoryPagerTest {
    @Test
    fun `short pages continue and an inclusive boundary is requested only once`() = runBlocking {
        val requested = mutableListOf<Long>()
        val indexed = mutableListOf<List<Long>>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                when (cursor) {
                    0L -> listOf(100L, 80L)
                    80L -> listOf(80L, 70L)
                    70L -> listOf(70L)
                    else -> error("Unexpected cursor $cursor")
                }
            },
            messageId = { it },
            onPage = { indexed += it },
        )

        assertEquals(listOf(0L, 80L, 70L), requested)
        assertEquals(listOf(listOf(100L, 80L), listOf(80L, 70L), listOf(70L)), indexed)
    }

    @Test
    fun `an empty page finishes without another request`() = runBlocking {
        val requested = mutableListOf<Long>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                if (cursor == 0L) listOf(100L, 80L) else emptyList()
            },
            messageId = { it },
            onPage = {},
        )

        assertEquals(listOf(0L, 80L), requested)
    }

    @Test
    fun `a cursor cycle finishes after indexing the final response`() = runBlocking {
        val requested = mutableListOf<Long>()
        val indexed = mutableListOf<List<Long>>()

        paginateGetChatHistory(
            fetchPage = { cursor ->
                requested += cursor
                when (cursor) {
                    0L -> listOf(100L, 80L)
                    80L -> listOf(80L, 100L)
                    100L -> listOf(100L, 80L)
                    else -> error("Unexpected cursor $cursor")
                }
            },
            messageId = { it },
            onPage = { indexed += it },
        )

        assertEquals(listOf(0L, 80L, 100L), requested)
        assertEquals(3, indexed.size)
    }

    @Test
    fun `the page limit fails instead of returning a partial history`() = runBlocking {
        var requests = 0
        val error = runCatching {
            paginateGetChatHistory(
                fetchPage = { cursor ->
                    requests++
                    val first = if (cursor == 0L) 100L else cursor
                    listOf(first, first - 1L)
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
