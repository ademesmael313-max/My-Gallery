package com.mygallery.tdlib

import com.mygallery.core.tdlib.TELEGRAM_CREDENTIAL_STORAGE_MESSAGE
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.core.tdlib.parseTelegramApiCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Saves app-entered API credentials and performs one serialized TDLib replacement. */
internal suspend fun AndroidTdlibController.saveTelegramApiCredentialsImpl(
    apiId: String,
    apiHash: String,
) {
    val credentials = parseTelegramApiCredentials(apiId, apiHash)
    if (logoutInProgress.get()) {
        throw CancellationException("TDLib is logging out.")
    }

    // Cancel a queued ordinary start. If an older start is already inside the mutex, this call
    // waits for it and then replaces that generation with the newly saved pair.
    startRequested.set(false)
    withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            initializing.set(true)
            try {
                try {
                    credentialStore.write(credentials)
                } catch (_: Exception) {
                    // Do not expose Keystore, file-path, or cryptographic exception details.
                    throw IllegalStateException(TELEGRAM_CREDENTIAL_STORAGE_MESSAGE)
                }

                started.set(true)
                // AUTHENTICATING keeps the top-level destination on sign-in while the new native
                // client is created. It also prevents a brief gallery destination during restart.
                mutableState.value = TdlibState(status = TdlibStatus.AUTHENTICATING)
                try {
                    replaceClient()
                    initialize()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    val message = "TDLib could not start. Check the local configuration and try again."
                    fail(message)
                    throw IllegalStateException(message)
                } catch (_: LinkageError) {
                    val message = "TDLib native library could not be linked."
                    fail(message)
                    throw IllegalStateException(message)
                }
                if (mutableState.value.status == TdlibStatus.ERROR) {
                    throw IllegalStateException(
                        mutableState.value.message
                            ?: "TDLib could not start. Check the local configuration and try again.",
                    )
                }
            } finally {
                initializing.set(false)
            }
        }
    }
}
