package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloodWaitPolicyTest {
    @Test
    fun `waits for the exact advertised flood wait`() {
        val wait = FloodWaitPolicy.from(429, "FLOOD_WAIT_17")

        assertEquals(FloodWait(17), wait)
        assertEquals(17_000L, FloodWaitPolicy.delayMillis(wait!!))
    }

    @Test
    fun `does not retry unrelated errors or other status codes`() {
        assertNull(FloodWaitPolicy.from(400, "FLOOD_WAIT_17"))
        assertNull(FloodWaitPolicy.from(429, " Too many requests"))
        assertNull(FloodWaitPolicy.from(500, "FLOOD_WAIT_17"))
    }
}
