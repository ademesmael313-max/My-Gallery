package com.mygallery.tdlib

import com.mygallery.BuildConfig
import com.mygallery.core.tdlib.parseTelegramConfig
import javax.inject.Inject
import javax.inject.Singleton

/** Build-time values loaded from the ignored repository-root local.properties file. */
@Singleton
class TdlibConfig @Inject constructor() {
    private val config = parseTelegramConfig(
        apiId = BuildConfig.TELEGRAM_API_ID,
        apiHash = BuildConfig.TELEGRAM_API_HASH,
        inviteLink = BuildConfig.TELEGRAM_INVITE_LINK,
    )

    val apiId: Int? = config.apiId
    val apiHash: String = config.apiHash
    // Resolved only after authorization; never log or hard-code this value.
    val inviteLink: String = config.inviteLink
    val applicationVersion: String = BuildConfig.VERSION_NAME
}
