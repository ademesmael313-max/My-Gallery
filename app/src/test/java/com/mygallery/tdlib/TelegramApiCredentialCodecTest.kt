package com.mygallery.tdlib

import com.mygallery.core.tdlib.TelegramApiCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TelegramApiCredentialCodecTest {
    @Test
    fun `credential codec round trips the normalized pair`() {
        val credentials = TelegramApiCredentials(12345, "test-hash")

        val decoded = decodeTelegramApiCredentials(encodeTelegramApiCredentials(credentials))

        assertEquals(credentials, decoded)
    }

    @Test
    fun `credential codec rejects truncated or invalid plaintext`() {
        assertThrows(IllegalArgumentException::class.java) {
            decodeTelegramApiCredentials(byteArrayOf(1, 2, 3))
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeTelegramApiCredentials(
                byteArrayOf(1, 0, 0, 0, 1, 0, 0, 0, 2, 65),
            )
        }
    }
}
