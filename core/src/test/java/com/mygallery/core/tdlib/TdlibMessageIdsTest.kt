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
}
