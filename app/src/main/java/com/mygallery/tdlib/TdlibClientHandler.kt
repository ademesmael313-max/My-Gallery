package com.mygallery.tdlib

import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.ChannelSyncStatus
import com.mygallery.core.tdlib.FloodWaitPolicy
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIAL_STORAGE_MESSAGE
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.drinkless.tdlib.JsonClient
import org.json.JSONException
import org.json.JSONObject

/** Internal client lifecycle, request correlation, and the single TDLib receive loop. */

internal fun AndroidTdlibController.startImpl() {
    if (logoutInProgress.get()) return
    val status = mutableState.value.status
    if (status == TdlibStatus.WAITING_FOR_API_CREDENTIALS) return
    val canStart = !started.get() || status == TdlibStatus.IDLE ||
        status == TdlibStatus.CLOSED || status == TdlibStatus.ERROR
    if (!canStart) return

    started.set(true)
    startRequested.set(true)
    mutableState.value = TdlibState(status = TdlibStatus.STARTING)
    scope.launch {
        lifecycleMutex.withLock {
            // A credential save can cancel a queued start by clearing this flag. The mutex makes
            // that handoff deterministic; only one native client generation is created at a time.
            while (startRequested.getAndSet(false)) {
                initializing.set(true)
                try {
                    replaceClient()
                    initialize()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    fail("TDLib could not start. Check the local configuration and try again.")
                } catch (_: LinkageError) {
                    fail("TDLib native library could not be linked.")
                } finally {
                    initializing.set(false)
                }
            }
        }
    }
}

/** Stops the previous native generation before any replacement client can be created. */
internal suspend fun AndroidTdlibController.replaceClient() {
    closeRequested.set(true)
    val oldReceiveJob = receiveJob
    val oldDownloadWorkersJob = downloadWorkersJob
    val oldSyncScheduleJob = syncScheduleJob
    cancelChannelSync()
    resetDownloadWorkers()
    downloadQueue.close()

    val oldId = clientId
    // Invalidate the generation before cancellation completes so late native updates cannot
    // authorize a request or mutate state belonging to the replacement.
    clientId = null
    channelId = null
    readyHandledForClient = null
    pendingRequests.values.forEach { it.result.cancel() }
    pendingRequests.clear()

    if (oldId != null) {
        try {
            JsonClient.send(oldId, JSONObject().put("@type", "close").toString())
        } catch (_: Exception) {
            // The old client may already be closed; joining its receive loop is still required.
        } catch (_: LinkageError) {
            // The native library may already be unavailable during process teardown.
        }
    }
    oldReceiveJob?.join()
    oldDownloadWorkersJob?.join()
    oldSyncScheduleJob?.join()
    receiveJob = null

    parametersSent.set(false)
    databaseEncryptionReady.set(false)
    databaseKey = null
    activeApiId = null
    activeApiHash = ""
    useLegacyDatabaseKey = false
    databaseDirectoryHasFiles = false
    downloadWorkersStarted.set(false)
    // A closed Channel cannot be reused. Install a fresh queue only after its old workers stop.
    downloadQueue = Channel(Channel.UNLIMITED)
    mutableSyncState.value = ChannelSyncState()
    closeRequested.set(false)
}

internal suspend fun AndroidTdlibController.initialize() {
    val credentials = try {
        config.currentCredentials()
    } catch (_: Exception) {
        activeApiId = null
        activeApiHash = ""
        mutableState.value = TdlibState(
            status = TdlibStatus.WAITING_FOR_API_CREDENTIALS,
            message = TELEGRAM_CREDENTIAL_STORAGE_MESSAGE,
        )
        return
    }
    val apiId = credentials.apiId
    val apiHash = credentials.apiHash
    if (apiId == null || apiId <= 0 || apiHash.isBlank()) {
        activeApiId = null
        activeApiHash = ""
        mutableState.value = TdlibState(
            status = TdlibStatus.WAITING_FOR_API_CREDENTIALS,
            message = TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE,
        )
        return
    }
    // Capture one consistent pair for this client. Saving a replacement while an old client is
    // closing cannot change the parameters sent by that old generation.
    activeApiId = apiId
    activeApiHash = apiHash

    try {
        if (clientId != null) {
            // Defensive cleanup for direct internal callers; normal starts use replaceClient().
            clientId = null
            channelId = null
            pendingRequests.values.forEach { it.result.cancel() }
            pendingRequests.clear()
            resetDownloadWorkers(preserveVisible = true)
        }
        // Let the previous receive loop finish before creating a client after logout.
        receiveJob?.join()
        receiveJob = null
        // Load before touching JsonClient so its static initializer cannot print a native
        // path/stack trace. The official binding is retained byte-for-byte.
        System.loadLibrary("tdjsonjava")
        // TDLib defaults to verbose native logging. Install an empty log stream before
        // creating a client so requests, response payloads, and photo metadata cannot leak.
        TdlibLogging.disableNativeLogging()
        prepareDatabaseKey()
        val id = JsonClient.createClientId()
        clientId = id
        channelId = null
        receiveJob = scope.launch { receiveLoop(id) }
        sendFireAndForget(
            id,
            JSONObject()
                .put("@type", "getOption")
                .put("name", "version"),
        )
    } catch (error: CancellationException) {
        throw error
    } catch (_: UnsatisfiedLinkError) {
        fail("TDLib native library is missing or incompatible with this device ABI.")
    } catch (_: LinkageError) {
        fail("TDLib native library could not be linked.")
    } catch (_: SecurityException) {
        fail("Secure database storage is unavailable. Your existing data was not deleted.")
    } catch (_: Exception) {
        fail("TDLib could not start. Check the local configuration and try again.")
    }
}

internal suspend fun AndroidTdlibController.receiveLoop(id: Int) {
    try {
        while (currentCoroutineContext().isActive && clientId == id) {
            // receive is blocking, but only this single thread may call it concurrently.
            val json = JsonClient.receive(1.0) ?: continue
            dispatchUpdate(JSONObject(json), id)
        }
    } catch (error: JSONException) {
        if (currentCoroutineContext().isActive && clientId == id) {
            fail("TDLib returned an invalid JSON response.")
        }
    } catch (error: Exception) {
        if (currentCoroutineContext().isActive && clientId == id) {
            fail("TDLib update loop stopped. Your local data was not deleted.")
        }
    } catch (error: LinkageError) {
        if (currentCoroutineContext().isActive && clientId == id) {
            fail("TDLib native update loop stopped. Your local data was not deleted.")
        }
    }
}

internal fun AndroidTdlibController.dispatchUpdate(update: JSONObject, id: Int) {
    val extra = update.optString("@extra", "")
    if (clientId != id) {
        // A late response from a replaced native client must not complete a request or
        // authorize an update for the new session.
        if (extra.isNotEmpty()) {
            val pending = pendingRequests[extra]
            if (pending?.clientId == id && pendingRequests.remove(extra, pending)) {
                pending.result.cancel()
            }
        }
        return
    }
    if (extra.isNotEmpty()) {
        val pending = pendingRequests[extra] ?: return
        if (pending.clientId != id) {
            if (pendingRequests.remove(extra, pending)) pending.result.cancel()
            return
        }
        if (update.optString("@type", "") == "error") {
            handleError(update, id, extra, pending)
        } else if (pendingRequests.remove(extra, pending)) {
            pending.result.complete(update)
        }
        return
    }

    when (update.optString("@type", "")) {
        "updateAuthorizationState" ->
            handleAuthorization(update.getJSONObject("authorization_state"), id)
        "updateNewMessage" -> update.optJSONObject("message")?.let { onNewMessage(it, id) }
        "updateMessageContent", "updateMessageEdited" -> {
            val chatId = update.optLong("chat_id", 0L)
            val messageId = update.optLong("message_id", 0L)
            onMessageChanged(chatId, messageId, id)
        }
        "updateDeleteMessages" -> onMessagesDeleted(update, id)
        "updateFile" -> update.optJSONObject("file")?.let { onFileUpdated(it, id) }
        "updateChatJoinResult" -> {
            val result = update.optJSONObject("result")
            when (result?.optString("@type", "")) {
                "chatJoinRequestResultApproved" -> {
                    if (update.optLong("chat_id", 0L) != 0L) syncChannel()
                }
                "chatJoinRequestResultDeclined" -> mutableSyncState.value =
                    mutableSyncState.value.copy(
                        status = ChannelSyncStatus.ERROR,
                        message = "The channel join request was declined.",
                    )
            }
        }
    }
}

internal fun AndroidTdlibController.sendFireAndForget(
    id: Int,
    body: JSONObject,
    reportErrors: Boolean = true,
    allowFloodWait: Boolean = true,
    sendRequest: ((String) -> Unit)? = null,
) {
    scope.launch {
        try {
            request(
                id,
                body,
                allowFloodWait = allowFloodWait,
                sendRequest = sendRequest,
            )
        } catch (error: CancellationException) {
            // The client was closed or the request was superseded.
        } catch (error: Exception) {
            if (reportErrors) {
                fail("TDLib request failed. Your local data was not deleted.")
            }
        } catch (error: LinkageError) {
            if (reportErrors) {
                fail("TDLib native request failed. Your local data was not deleted.")
            }
        }
    }
}

internal suspend fun AndroidTdlibController.request(
    id: Int,
    body: JSONObject,
    allowFloodWait: Boolean = true,
    sendRequest: ((String) -> Unit)? = null,
): JSONObject {
    if (closeRequested.get() || clientId != id) {
        throw CancellationException("The TDLib client generation changed.")
    }
    val extra = "request-${requestIds.incrementAndGet()}"
    val requestSender = sendRequest
    val pending = PendingRequest(
        clientId = id,
        body = body.put("@extra", extra).toString(),
        result = CompletableDeferred(),
        allowFloodWait = allowFloodWait,
        sendRequest = { payload ->
            if (closeRequested.get() || clientId != id) {
                throw CancellationException("The TDLib client generation changed.")
            }
            if (requestSender != null) requestSender(payload) else JsonClient.send(id, payload)
        },
    )
    pendingRequests[extra] = pending
    try {
        pending.sendRequest(pending.body)
    } catch (error: Exception) {
        pendingRequests.remove(extra, pending)
        pending.result.completeExceptionally(error)
        throw error
    } catch (error: LinkageError) {
        pendingRequests.remove(extra, pending)
        pending.result.completeExceptionally(error)
        throw error
    }
    try {
        val response = pending.result.await()
        if (closeRequested.get() || clientId != id) {
            throw CancellationException("The TDLib client generation changed.")
        }
        return response
    } catch (error: CancellationException) {
        // Do not leave a deferred result attached to a caller which has already gone away.
        pending.result.cancel()
        throw error
    } finally {
        // A cancelled caller must not leave a response or retry attached to this request.
        pendingRequests.remove(extra, pending)
    }
}

internal fun AndroidTdlibController.handleError(
    error: JSONObject,
    id: Int,
    extra: String,
    pending: PendingRequest?,
) {
    if (pending == null) return
    if (pending.clientId != id || clientId != id) {
        if (pendingRequests.remove(extra, pending)) pending.result.cancel()
        return
    }
    val code = error.optInt("code", 0)
    val message = error.optString("message", "TDLib request failed")
    val wait = FloodWaitPolicy.from(code, message)

    if (wait != null && pending.allowFloodWait &&
        pending.retryScheduled.compareAndSet(false, true)
    ) {
        scope.launch {
            // Never tight-loop: honor the server-provided delay before one retry.
            delay(FloodWaitPolicy.delayMillis(wait))
            if (closeRequested.get() || clientId != id) {
                if (pendingRequests.remove(extra, pending)) pending.result.cancel()
                return@launch
            }
            if (pendingRequests[extra] !== pending) return@launch
            pending.retryScheduled.set(false)
            try {
                pending.sendRequest(pending.body)
            } catch (retryError: Exception) {
                if (pendingRequests.remove(extra, pending)) {
                    pending.result.completeExceptionally(retryError)
                }
            } catch (retryError: LinkageError) {
                if (pendingRequests.remove(extra, pending)) {
                    pending.result.completeExceptionally(retryError)
                }
            }
        }
        return
    }

    if (pendingRequests.remove(extra, pending)) {
        pending.result.completeExceptionally(TdlibRequestException(code, message))
    }
}

internal fun AndroidTdlibController.fail(message: String) {
    mutableState.value = TdlibState(
        status = TdlibStatus.ERROR,
        message = message,
    )
}

internal fun AndroidTdlibController.requireClient(): Int = clientId
    ?: throw IllegalStateException("TDLib is not ready.")

internal fun AndroidTdlibController.requireClientGeneration(id: Int) {
    if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
        throw CancellationException("The TDLib client generation changed.")
    }
}

internal fun AndroidTdlibController.closeImpl() {
    startRequested.set(false)
    val firstCloseRequest = closeRequested.compareAndSet(false, true)
    // A credential rejection can arrive after another close request. If a native generation is
    // still present, finish its best-effort close instead of returning and leaking that client.
    if (!firstCloseRequest && clientId == null) return
    cancelChannelSync()
    resetDownloadWorkers()
    downloadQueue.close()
    val id = clientId
    if (id == null) {
        mutableState.value = TdlibState(status = TdlibStatus.CLOSED)
        return
    }
    mutableState.value = TdlibState(
        status = TdlibStatus.CLOSING,
        authorizationState = "authorizationStateClosing",
    )
    scope.launch {
        try {
            JsonClient.send(id, JSONObject().put("@type", "close").toString())
        } catch (error: Exception) {
            // Closing is best-effort during process teardown; never crash the host app.
        } catch (error: LinkageError) {
            // The native library may already have been unloaded by the OS.
        }
    }
}

internal fun Throwable.userMessage(): String = when (this) {
    is TdlibRequestException -> when (code) {
        401 -> "The secure database session could not be unlocked."
        420, 429 -> "Too many requests. Try again later."
        else -> "TDLib could not complete this request. Try again."
    }
    else -> "TDLib could not complete this request. Try again."
}
