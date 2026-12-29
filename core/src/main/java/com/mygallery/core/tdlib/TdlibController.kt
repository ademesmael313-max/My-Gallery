package com.mygallery.core.tdlib

import kotlinx.coroutines.flow.StateFlow

enum class TdlibStatus {
    IDLE,
    STARTING,
    WAITING_FOR_PARAMETERS,
    WAITING_FOR_PHONE_NUMBER,
    WAITING_FOR_CODE,
    WAITING_FOR_PASSWORD,
    AUTHENTICATING,
    READY,
    LOGGING_OUT,
    CLOSING,
    CLOSED,
    ERROR,
}

data class TdlibState(
    val status: TdlibStatus = TdlibStatus.IDLE,
    val authorizationState: String? = null,
    val message: String? = null,
)

enum class ChannelSyncStatus {
    IDLE,
    RESOLVING_CHANNEL,
    SYNCING,
    COMPLETE,
    ERROR,
}

data class ChannelSyncState(
    val status: ChannelSyncStatus = ChannelSyncStatus.IDLE,
    val chatId: Long? = null,
    val indexedCount: Int = 0,
    val totalMessages: Int? = null,
    val message: String? = null,
)

/** App-module TDLib implementation is bound to this contract for feature ViewModels. */
interface TdlibController {
    val state: StateFlow<TdlibState>
    val syncState: StateFlow<ChannelSyncState>

    /** Idempotent; safe to call from Application.onCreate and after a completed logout. */
    fun start()

    suspend fun submitPhoneNumber(phoneNumber: String)

    suspend fun submitAuthenticationCode(code: String)

    suspend fun submitPassword(password: String)

    /** Starts or resumes channel synchronization in the application background scope. */
    fun syncChannel()

    /** Logs out of TDLib and clears the local gallery and synchronization cache. */
    fun logout()

    /** Sends TDLib close and stops delivering updates. Safe when initialization failed. */
    fun close()
}
