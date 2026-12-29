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

/** App-module TDLib implementation is bound to this contract for feature ViewModels. */
interface TdlibController {
    val state: StateFlow<TdlibState>

    /** Idempotent; safe to call from Application.onCreate. */
    fun start()

    /** Sends TDLib close and stops delivering updates. Safe when initialization failed. */
    fun close()
}
