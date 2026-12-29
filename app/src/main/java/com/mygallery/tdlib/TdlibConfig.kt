package com.mygallery.tdlib

import com.mygallery.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton

/** Build-time values loaded from the ignored repository-root local.properties file. */
@Singleton
class TdlibConfig @Inject constructor() {
    val apiId: Int? = BuildConfig.TELEGRAM_API_ID.toIntOrNull()
    val apiHash: String = BuildConfig.TELEGRAM_API_HASH
    // Read for the later invite/channel sync phase; never log or hard-code this value.
    val inviteLink: String = BuildConfig.TELEGRAM_INVITE_LINK
    val applicationVersion: String = BuildConfig.VERSION_NAME
}
