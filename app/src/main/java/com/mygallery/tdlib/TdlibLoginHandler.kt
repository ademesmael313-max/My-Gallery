package com.mygallery.tdlib

import android.content.Context
import android.os.Build
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIALS_REJECTED_MESSAGE
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.drinkless.tdlib.JsonClient
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Internal authorization, database-key, login, and logout handling. */

internal fun AndroidTdlibController.prepareDatabaseKey() {
    val databaseDirectory = context.getDir("tdlib", Context.MODE_PRIVATE)
    databaseDirectoryHasFiles = databaseKeyStore.databaseDirectoryHasFiles(databaseDirectory)
    val hadStoredKey = databaseKeyStore.hasStoredKey()
    databaseKey = databaseKeyStore.getOrCreateEncodedKey()
    // A database created by an older version has no wrapped key. Open it once with the
    // legacy empty key, then immediately re-key it. If that cannot be completed, stay locked.
    useLegacyDatabaseKey = databaseDirectoryHasFiles && !hadStoredKey
    databaseEncryptionReady.set(!useLegacyDatabaseKey)
}

internal fun AndroidTdlibController.handleAuthorization(authorization: JSONObject, id: Int) {
    if (clientId != id) return
    val type = authorization.optString("@type", "")

    // Parameters must still be sent while a legacy database is being migrated. Every other
    // active authorization state is held until the database is encrypted and re-keyed.
    if (type == "authorizationStateWaitTdlibParameters") {
        // A credential save deliberately keeps the sign-in destination visible while the new
        // client is being prepared. Ordinary startup retains the existing gallery-while-starting
        // behavior.
        val status = if (mutableState.value.status == TdlibStatus.AUTHENTICATING) {
            TdlibStatus.AUTHENTICATING
        } else {
            TdlibStatus.WAITING_FOR_PARAMETERS
        }
        mutableState.value = TdlibState(
            status = status,
            authorizationState = type,
        )
        if (parametersSent.compareAndSet(false, true)) sendParameters(id)
        return
    }
    if (!databaseEncryptionReady.get() &&
        type != "authorizationStateClosing" &&
        type != "authorizationStateClosed"
    ) {
        if (mutableState.value.status != TdlibStatus.ERROR) {
            val status = if (mutableState.value.status == TdlibStatus.AUTHENTICATING) {
                TdlibStatus.AUTHENTICATING
            } else {
                TdlibStatus.STARTING
            }
            mutableState.value = TdlibState(status = status)
        }
        return
    }

    val preserveError = mutableState.value.status == TdlibStatus.ERROR &&
        !logoutInProgress.get()
    val codeLength = if (type == "authorizationStateWaitCode" ||
        type == "authorizationStateWaitEmailCode"
    ) {
        authorization.optInt("code_length", 0).takeIf { it > 0 }
    } else {
        null
    }
    val status = when (type) {
        "authorizationStateWaitPhoneNumber" -> TdlibStatus.WAITING_FOR_PHONE_NUMBER
        "authorizationStateWaitCode", "authorizationStateWaitEmailCode" ->
            TdlibStatus.WAITING_FOR_CODE
        "authorizationStateWaitPassword" -> TdlibStatus.WAITING_FOR_PASSWORD
        "authorizationStateReady" -> TdlibStatus.READY
        "authorizationStateLoggingOut" -> TdlibStatus.LOGGING_OUT
        "authorizationStateClosing" -> TdlibStatus.CLOSING
        "authorizationStateClosed" -> TdlibStatus.CLOSED
        else -> TdlibStatus.AUTHENTICATING
    }
    if (!preserveError) {
        mutableState.value = TdlibState(
            status = status,
            authorizationState = type.ifEmpty { null },
            codeLength = codeLength,
        )
    }

    when (type) {
        "authorizationStateReady" -> {
            if (readyHandledForClient != id) {
                readyHandledForClient = id
                // Recover background work even when an earlier UI error is being preserved.
                ensureDownloadWorkers()
                syncChannel()
            }
        }
        "authorizationStateLoggingOut" -> {
            resetDownloadWorkers()
            cancelChannelSync()
        }
        "authorizationStateClosed" -> {
            clientId = null
            channelId = null
            cancelChannelSync()
            resetDownloadWorkers()
            pendingRequests.values.forEach { it.result.cancel() }
            pendingRequests.clear()
            mutableSyncState.value = ChannelSyncState()
            if (logoutInProgress.get()) {
                mutableState.value = TdlibState(
                    status = TdlibStatus.LOGGING_OUT,
                    authorizationState = type,
                )
                clearCacheAfterLogout()
            }
        }
    }
}

internal fun AndroidTdlibController.sendParameters(id: Int) {
    val apiId = activeApiId
    val apiHash = activeApiHash
    if (apiId == null || apiId <= 0 || apiHash.isBlank()) {
        showConnectionSetup(TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE)
        return
    }
    val key = databaseKey
    if (key.isNullOrEmpty()) {
        failDatabaseEncryption(id)
        return
    }
    val databaseDirectory = context.getDir("tdlib", Context.MODE_PRIVATE)
    val filesDirectory = File(context.filesDir, "tdlib-files").apply { mkdirs() }
    val language = Locale.getDefault().toLanguageTag().ifBlank { "en" }
    val deviceModel = Build.MODEL.ifBlank { "Android" }
    val legacy = useLegacyDatabaseKey

    // This is the flattened v1.8.72 schema. Do not use the removed nested TdlibParameters
    // object or enable_storage_optimizer/ignore_file_names fields from old examples.
    val parametersRequest = JSONObject()
        .put("@type", "setTdlibParameters")
        .put("use_test_dc", false)
        .put("database_directory", databaseDirectory.absolutePath)
        .put("files_directory", filesDirectory.absolutePath)
        .put("database_encryption_key", if (legacy) "" else key)
        .put("use_file_database", true)
        .put("use_chat_info_database", true)
        .put("use_message_database", true)
        .put("use_secret_chats", false)
        .put("api_id", apiId)
        .put("api_hash", apiHash)
        .put("system_language_code", language)
        .put("device_model", deviceModel)
        .put("system_version", Build.VERSION.RELEASE)
        .put("application_version", config.applicationVersion.ifBlank { "unknown" })
    scope.launch {
        try {
            request(id, parametersRequest)
            if (legacy) {
                request(
                    id,
                    JSONObject()
                        .put("@type", "setDatabaseEncryptionKey")
                        .put("new_encryption_key", key),
                )
                useLegacyDatabaseKey = false
                databaseEncryptionReady.set(true)
                refreshAuthorizationState(id)
            }
        } catch (error: TdlibRequestException) {
            if (error.code == 401 && !legacy && databaseDirectoryHasFiles) {
                // The wrapped key may have been created just before an interrupted upgrade.
                // Try the legacy database once, then re-key it; never delete it on this path.
                useLegacyDatabaseKey = true
                databaseEncryptionReady.set(false)
                sendParameters(id)
            } else if (isTelegramCredentialError(error)) {
                showConnectionSetup(TELEGRAM_CREDENTIALS_REJECTED_MESSAGE)
            } else {
                failDatabaseEncryption(id)
            }
        } catch (_: CancellationException) {
            // The client was closed or the request was superseded.
        } catch (_: Exception) {
            failDatabaseEncryption(id)
        } catch (_: LinkageError) {
            failDatabaseEncryption(id)
        }
    }
}

internal suspend fun AndroidTdlibController.refreshAuthorizationState(id: Int) {
    if (clientId != id) return
    val authorization = request(id, JSONObject().put("@type", "getAuthorizationState"))
    if (clientId == id) handleAuthorization(authorization, id)
}

private fun isTelegramCredentialError(error: TdlibRequestException): Boolean {
    // setTdlibParameters uses 400 for malformed or rejected API parameters. Some TDLib versions
    // report an API-specific 401 instead, so recognize those messages without exposing them.
    if (error.code == 400) return true
    if (error.code != 401) return false
    val message = error.tdMessage.lowercase()
    return listOf("api", "hash", "parameter").any { message.contains(it) }
}

/** Stops the rejected client and exposes the app-based credential setup instead of a build error. */
internal fun AndroidTdlibController.showConnectionSetup(message: String) {
    closeImpl()
    // closeImpl captured the old ID for its best-effort close request. Invalidate it now so a late
    // authorization update cannot move the UI out of credential setup.
    clientId = null
    channelId = null
    pendingRequests.values.forEach { it.result.cancel() }
    pendingRequests.clear()
    activeApiId = null
    activeApiHash = ""
    parametersSent.set(false)
    mutableState.value = TdlibState(
        status = TdlibStatus.WAITING_FOR_API_CREDENTIALS,
        message = message,
    )
}

internal fun AndroidTdlibController.failDatabaseEncryption(id: Int) {
    databaseEncryptionReady.set(false)
    fail("TDLib database encryption could not be initialized. Your existing data was not deleted.")
    scope.launch {
        try {
            JsonClient.send(id, JSONObject().put("@type", "close").toString())
        } catch (_: Exception) {
            // The original security error remains visible; closing is best effort.
        } catch (_: LinkageError) {
            // The native library may already be unavailable.
        }
    }
}

internal suspend fun AndroidTdlibController.submitPhoneNumberImpl(phoneNumber: String) {
    val number = phoneNumber.trim()
    require(number.isNotEmpty()) { "Enter your phone number." }
    val id = requireClient()
    request(
        id,
        JSONObject()
            .put("@type", "setAuthenticationPhoneNumber")
            .put("phone_number", number)
            .put("settings", JSONObject.NULL),
    )
}

internal suspend fun AndroidTdlibController.submitAuthenticationCodeImpl(code: String) {
    val value = code.trim()
    require(value.isNotEmpty()) { "Enter the authentication code." }
    val id = requireClient()
    request(
        id,
        JSONObject()
            .put("@type", "checkAuthenticationCode")
            .put("code", value),
    )
}

internal suspend fun AndroidTdlibController.submitPasswordImpl(password: String) {
    require(password.isNotEmpty()) { "Enter your 2-step verification password." }
    val id = requireClient()
    request(
        id,
        JSONObject()
            .put("@type", "checkAuthenticationPassword")
            .put("password", password),
    )
}

internal fun AndroidTdlibController.clearCacheAfterLogout() {
    scope.launch {
        try {
            faceIndexingController.stop()
            peopleDao.clearPeopleData()
            mediaDao.clearCache()
            faceDataCipher.deleteKey()
            mutableState.value = TdlibState(status = TdlibStatus.CLOSED)
        } catch (error: Exception) {
            mutableState.value = TdlibState(
                status = TdlibStatus.ERROR,
                message = "TDLib logged out, but the local cache could not be cleared. Contact support before retrying.",
            )
        } finally {
            logoutInProgress.set(false)
        }
    }
}

internal fun AndroidTdlibController.logoutImpl() {
    startRequested.set(false)
    if (!logoutInProgress.compareAndSet(false, true)) return
    cancelChannelSync()
    mutableState.value = TdlibState(
        status = TdlibStatus.LOGGING_OUT,
        authorizationState = "authorizationStateLoggingOut",
    )
    mutableSyncState.value = ChannelSyncState()
    scope.launch {
        val id = clientId
        if (id == null) {
            clearCacheAfterLogout()
            return@launch
        }
        var failed = false
        try {
            request(
                id,
                JSONObject().put("@type", "logOut"),
                allowFloodWait = false,
            )
            // authorizationStateClosed performs the cache clear after TDLib confirms logout.
        } catch (error: CancellationException) {
            // Closing the client cancels pending requests; the closed update owns cleanup.
            failed = clientId != null && !closeRequested.get()
        } catch (error: Exception) {
            failed = true
            mutableState.value = TdlibState(
                status = TdlibStatus.ERROR,
                message = "TDLib logout failed: ${error.userMessage()}",
            )
        }
        if (failed) logoutInProgress.set(false)
    }
}
