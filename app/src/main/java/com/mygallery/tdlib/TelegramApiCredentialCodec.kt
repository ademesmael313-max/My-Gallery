package com.mygallery.tdlib

import com.mygallery.core.tdlib.TelegramApiCredentials
import com.mygallery.core.tdlib.parseTelegramApiCredentials
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

private const val CREDENTIAL_FORMAT_VERSION = 1
private const val CREDENTIAL_HEADER_BYTES = 9

/**
 * Binary representation used only inside the encrypted credential file.
 *
 * The plaintext is never written directly. Keep this codec separate from Android Keystore so its
 * validation and round-trip behavior can be tested without a device.
 */
internal fun encodeTelegramApiCredentials(credentials: TelegramApiCredentials): ByteArray {
    val normalized = parseTelegramApiCredentials(
        credentials.apiId.toString(),
        credentials.apiHash,
    )
    val hashBytes = normalized.apiHash.toByteArray(StandardCharsets.UTF_8)
    return try {
        ByteBuffer.allocate(CREDENTIAL_HEADER_BYTES + hashBytes.size)
            .put(CREDENTIAL_FORMAT_VERSION.toByte())
            .putInt(normalized.apiId)
            .putInt(hashBytes.size)
            .put(hashBytes)
            .array()
    } finally {
        hashBytes.fill(0)
    }
}

internal fun decodeTelegramApiCredentials(plaintext: ByteArray): TelegramApiCredentials {
    if (plaintext.size < CREDENTIAL_HEADER_BYTES ||
        plaintext[0] != CREDENTIAL_FORMAT_VERSION.toByte()
    ) {
        throw IllegalArgumentException("Invalid Telegram credential format.")
    }

    val buffer = ByteBuffer.wrap(plaintext)
    buffer.get() // version, checked above
    val apiId = buffer.int
    val hashLength = buffer.int
    if (apiId <= 0 || hashLength <= 0 || hashLength != buffer.remaining()) {
        throw IllegalArgumentException("Invalid Telegram credential format.")
    }

    val hashBytes = ByteArray(hashLength)
    return try {
        buffer.get(hashBytes)
        parseTelegramApiCredentials(apiId.toString(), String(hashBytes, StandardCharsets.UTF_8))
    } finally {
        hashBytes.fill(0)
    }
}
