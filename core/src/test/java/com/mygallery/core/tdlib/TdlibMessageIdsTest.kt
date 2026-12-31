package com.mygallery.core.tdlib

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibMessageIdsTest {
    @Test
    fun `persistent server IDs use cleared TDLib type bits`() {
        assertTrue(isPersistentTdlibMessageId(1L shl 20))
        assertTrue(isPersistentTdlibMessageId(123L shl 20))
    }

    @Test
    fun `positive temporary and local IDs are not persistent`() {
        assertFalse(isPersistentTdlibMessageId(1L))
        assertFalse(isPersistentTdlibMessageId((1L shl 20) + 1L))
        assertFalse(isPersistentTdlibMessageId((1L shl 20) + 2L))
        assertFalse(isPersistentTdlibMessageId(-1L))
        assertFalse(isPersistentTdlibMessageId(0L))
    }

    @Test
    fun `ordinary local ids are valid but scheduled ids are not request cursors`() {
        assertTrue(isValidTdlibMessageId((1L shl 20) + 1L))
        assertTrue(isValidTdlibMessageId((1L shl 20) + 2L))
        assertFalse(isValidTdlibMessageId((1L shl 20) + 4L))
        assertFalse(isValidTdlibMessageId((1L shl 20) + 5L))
        assertFalse(isValidTdlibMessageId((1L shl 20) + 6L))
        assertFalse(isValidTdlibMessageId(-1L))
    }

    @Test
    fun `request cursors round to server boundaries without incrementing aligned ids`() {
        assertTrue(nextTdlibServerMessageId(123L shl 20) == (123L shl 20))
        assertTrue(nextTdlibServerMessageId((123L shl 20) + 1L) == (124L shl 20))
        assertTrue(nextTdlibServerMessageId((123L shl 20) + 1_048_562L) == (124L shl 20))
        assertTrue(nextTdlibServerMessageId(0L) == 0L)
    }

    @Test
    fun `the largest aligned cursor stays in range and later IDs are rejected`() {
        val maximum = Int.MAX_VALUE.toLong() shl 20
        assertTrue(isPersistentTdlibMessageId(maximum))
        assertTrue(nextTdlibServerMessageId(maximum) == maximum)
        assertTrue(
            runCatching { nextTdlibServerMessageId(maximum + 1L) }
                .exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `rounding uses all twenty low type bits and rejects malformed ids`() {
        assertTrue(nextTdlibServerMessageId((123L shl 20) + 9L) == (124L shl 20))
        assertTrue(nextTdlibServerMessageId((123L shl 20) + 1_048_562L) == (124L shl 20))
        assertFalse(isValidTdlibMessageId((123L shl 20) + 8L))
    }
}
