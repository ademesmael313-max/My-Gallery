package com.mygallery.core.tdlib

const val INVALID_TELEGRAM_API_ID_MESSAGE = "Enter a valid Telegram API ID."
const val INVALID_TELEGRAM_API_HASH_MESSAGE = "Enter your Telegram API hash."
const val TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE =
    "Enter your Telegram API ID and API hash to connect."
const val TELEGRAM_CREDENTIALS_REJECTED_MESSAGE =
    "Telegram rejected the API ID or API hash. Check both values and try again."
const val TELEGRAM_CREDENTIAL_STORAGE_MESSAGE =
    "Secure Telegram credential storage is unavailable. Try entering the API ID and hash again."

/**
 * Telegram API credentials entered in the app. The redacted representation prevents accidental
 * logging of the hash if a developer inspects this value.
 */
data class TelegramApiCredentials(
    val apiId: Int,
    val apiHash: String,
) {
    override fun toString(): String = "TelegramApiCredentials(apiId=$apiId, apiHash=***)"
}

/** Validates and normalizes credentials without persisting or logging either value. */
fun parseTelegramApiCredentials(apiId: String, apiHash: String): TelegramApiCredentials {
    val normalizedId = apiId.trim().toIntOrNull()?.takeIf { it > 0 }
        ?: throw IllegalArgumentException(INVALID_TELEGRAM_API_ID_MESSAGE)
    val normalizedHash = apiHash.trim()
    if (normalizedHash.isEmpty()) {
        throw IllegalArgumentException(INVALID_TELEGRAM_API_HASH_MESSAGE)
    }
    return TelegramApiCredentials(normalizedId, normalizedHash)
}

/** Telegram settings parsed from the ignored, build-time local.properties file. */
data class TelegramConfig(
    val apiId: Int?,
    val apiHash: String,
    val inviteLink: String,
)

/**
 * Normalizes local configuration without logging or persisting credential values.
 * Invalid IDs remain null so the existing startup validation can show a safe error.
 */
fun parseTelegramConfig(
    apiId: String,
    apiHash: String,
    inviteLink: String,
): TelegramConfig = TelegramConfig(
    apiId = apiId.trim().toIntOrNull(),
    apiHash = apiHash.trim(),
    inviteLink = inviteLink.trim(),
)
