package com.mygallery.tdlib

import com.mygallery.BuildConfig
import com.mygallery.core.tdlib.TelegramConfig
import com.mygallery.core.tdlib.parseTelegramConfig
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves Telegram settings for the current TDLib client.
 *
 * App-entered credentials are read from encrypted private storage. API ID/hash build fields are
 * intentionally absent; only the unrelated channel invite link remains a build-time value.
 */
@Singleton
class TdlibConfig @Inject constructor(
    private val credentialStore: TelegramApiCredentialStore,
) {
    private val buildConfig = parseTelegramConfig(
        apiId = "",
        apiHash = "",
        inviteLink = BuildConfig.TELEGRAM_INVITE_LINK,
    )

    /** Reads a consistent pair so a credential update cannot mix an old ID with a new hash. */
    fun currentCredentials(): TelegramConfig {
        val stored = credentialStore.read() ?: return buildConfig
        return buildConfig.copy(
            apiId = stored.apiId,
            apiHash = stored.apiHash,
        )
    }

    val apiId: Int?
        get() = currentCredentials().apiId

    val apiHash: String
        get() = currentCredentials().apiHash

    // Resolved only after authorization; never log or hard-code this value.
    val inviteLink: String
        get() = buildConfig.inviteLink

    val applicationVersion: String = BuildConfig.VERSION_NAME
}
