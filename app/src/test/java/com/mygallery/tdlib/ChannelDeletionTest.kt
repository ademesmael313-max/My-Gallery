package com.mygallery.tdlib

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelDeletionTest {
    @Test
    fun `properties are checked for every message before one batch`() = runBlocking {
        val propertyRequests = mutableListOf<Long>()
        val batches = mutableListOf<List<Long>>()

        deleteChannelMessagesWithProperties(
            chatId = CHAT_ID,
            messageIds = listOf(FIRST_ID, SECOND_ID),
            getMessage = { message(it) },
            getMessageProperties = { id ->
                propertyRequests += id
                properties(canDelete = true)
            },
            deleteMessages = { batches += it },
        )

        assertEquals(listOf(FIRST_ID, SECOND_ID), propertyRequests)
        assertEquals(listOf(listOf(FIRST_ID, SECOND_ID)), batches)
    }

    @Test
    fun `one denied properties response prevents the revoke batch`() = runBlocking {
        var deleteCalled = false
        var failure: Throwable? = null
        try {
            deleteChannelMessagesWithProperties(
                chatId = CHAT_ID,
                messageIds = listOf(FIRST_ID, SECOND_ID),
                getMessage = { message(it) },
                getMessageProperties = { id -> properties(canDelete = id == FIRST_ID) },
                deleteMessages = { deleteCalled = true },
            )
        } catch (error: Throwable) {
            failure = error
        }

        assertTrue(failure is SecurityException)
        assertFalse(deleteCalled)
    }

    @Test
    fun `missing messages are skipped without hiding remaining checks`() = runBlocking {
        val propertyRequests = mutableListOf<Long>()
        val batches = mutableListOf<List<Long>>()

        deleteChannelMessagesWithProperties(
            chatId = CHAT_ID,
            messageIds = listOf(FIRST_ID, SECOND_ID),
            getMessage = { if (it == SECOND_ID) null else message(it) },
            getMessageProperties = { id ->
                propertyRequests += id
                properties(canDelete = true)
            },
            deleteMessages = { batches += it },
        )

        assertEquals(listOf(FIRST_ID), propertyRequests)
        assertEquals(listOf(listOf(FIRST_ID)), batches)
    }

    @Test
    fun `telegram deletion rejection is propagated`() = runBlocking {
        val rejection = IllegalStateException("Telegram rejected deletion")
        var thrown: Throwable? = null
        try {
            deleteChannelMessagesWithProperties(
                chatId = CHAT_ID,
                messageIds = listOf(FIRST_ID),
                getMessage = { message(it) },
                getMessageProperties = { properties(canDelete = true) },
                deleteMessages = { throw rejection },
            )
        } catch (error: Throwable) {
            thrown = error
        }

        assertTrue(thrown === rejection)
    }

    @Test
    fun `missing properties response prevents local deletion`() = runBlocking {
        var deleteCalled = false
        var failure: Throwable? = null
        try {
            deleteChannelMessagesWithProperties(
                chatId = CHAT_ID,
                messageIds = listOf(FIRST_ID),
                getMessage = { message(it) },
                getMessageProperties = { null },
                deleteMessages = { deleteCalled = true },
            )
        } catch (error: Throwable) {
            failure = error
        }

        assertTrue(failure is IllegalStateException)
        assertFalse(deleteCalled)
    }

    @Test
    fun `a mismatched message response prevents deletion`() = runBlocking {
        var deleteCalled = false
        var failure: Throwable? = null
        try {
            deleteChannelMessagesWithProperties(
                chatId = CHAT_ID,
                messageIds = listOf(FIRST_ID),
                getMessage = { message(it + 1) },
                getMessageProperties = { properties(canDelete = true) },
                deleteMessages = { deleteCalled = true },
            )
        } catch (error: Throwable) {
            failure = error
        }

        assertTrue(failure is IllegalStateException)
        assertFalse(deleteCalled)
    }

    private fun message(id: Long): JSONObject = JSONObject()
        .put("chat_id", CHAT_ID)
        .put("id", id)

    private fun properties(canDelete: Boolean): JSONObject = JSONObject()
        .put("can_be_deleted_for_all_users", canDelete)

    private companion object {
        const val CHAT_ID = -1001234567890L
        const val FIRST_ID = 1_048_576L
        const val SECOND_ID = 2_048_576L
    }
}
