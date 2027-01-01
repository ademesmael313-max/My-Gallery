package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TelegramConfigTest {
    @Test
    fun `trims local properties without changing their values`() {
        val config = parseTelegramConfig(
            apiId = " 12345 ",
            apiHash = "  test-hash  ",
            inviteLink = "  https://t.me/+example  ",
        )

        assertEquals(12345, config.apiId)
        assertEquals("test-hash", config.apiHash)
        assertEquals("https://t.me/+example", config.inviteLink)
    }

    @Test
    fun `keeps malformed and blank values safe for startup validation`() {
        val config = parseTelegramConfig(
            apiId = "not-a-number",
            apiHash = "   ",
            inviteLink = " ",
        )

        assertNull(config.apiId)
        assertEquals("", config.apiHash)
        assertEquals("", config.inviteLink)
    }

    @Test
    fun `normalizes app entered credentials without exposing the hash in its description`() {
        val credentials = parseTelegramApiCredentials(" 12345 ", "  test-hash  ")

        assertEquals(12345, credentials.apiId)
        assertEquals("test-hash", credentials.apiHash)
        assertFalse(credentials.toString().contains("test-hash"))
    }

    @Test
    fun `rejects missing or malformed app entered credentials`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseTelegramApiCredentials("not-a-number", "test-hash")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseTelegramApiCredentials("12345", "  ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseTelegramApiCredentials("-1", "test-hash")
        }
    }
}
