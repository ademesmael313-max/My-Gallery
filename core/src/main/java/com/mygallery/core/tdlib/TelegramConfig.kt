package com.mygallery.core.tdlib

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
