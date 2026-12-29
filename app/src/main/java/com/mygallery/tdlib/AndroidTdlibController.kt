package com.mygallery.tdlib

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import com.mygallery.backup.Phase5WorkScheduler
import com.mygallery.core.backup.backupIdempotencyTokenFromCaption
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.PortableArchiveCodec
import com.mygallery.core.people.FaceIndexingController
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.ChannelSyncStatus
import com.mygallery.core.tdlib.FloodWaitPolicy
import com.mygallery.core.tdlib.paginateGetChatHistory
import com.mygallery.core.tdlib.resolveHistoryCursor
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.core.tdlib.fullDownloadPriority
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.offscreenFileIds
import com.mygallery.core.tdlib.thumbnailDownloadPriority
import com.mygallery.core.tdlib.visibleFileIds as visibleDownloadFileIds
import com.mygallery.data.local.FaceDataCipher
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.PeopleDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.drinkless.tdlib.JsonClient
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Official TDLib JSONJava implementation.
 *
 * The native library is deliberately loaded here, rather than allowing JsonClient's static
 * initializer to fail during class loading. All expected setup failures become TdlibState.ERROR.
 */
@Singleton
class AndroidTdlibController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: TdlibConfig,
    private val databaseKeyStore: TdlibDatabaseKeyStore,
    private val mediaDao: MediaDao,
    private val peopleDao: PeopleDao,
    private val faceDataCipher: FaceDataCipher,
    private val faceIndexingController: FaceIndexingController,
    private val phase5WorkScheduler: Phase5WorkScheduler,
) : TdlibController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val initializing = AtomicBoolean(false)
    private val closeRequested = AtomicBoolean(false)
    private val logoutInProgress = AtomicBoolean(false)
    private val parametersSent = AtomicBoolean(false)
    private val databaseEncryptionReady = AtomicBoolean(false)
    private val requestIds = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<String, PendingRequest>()
    private val mutableState = MutableStateFlow(TdlibState())
    private val mutableSyncState = MutableStateFlow(ChannelSyncState())

    override val state: StateFlow<TdlibState> = mutableState.asStateFlow()
    override val syncState: StateFlow<ChannelSyncState> = mutableSyncState.asStateFlow()

    @Volatile
    private var clientId: Int? = null

    @Volatile
    private var channelId: Long? = null

    @Volatile
    private var readyHandledForClient: Int? = null

    @Volatile
    private var databaseKey: String? = null

    @Volatile
    private var useLegacyDatabaseKey = false

    @Volatile
    private var databaseDirectoryHasFiles = false

    private var receiveJob: Job? = null
    private var syncJob: Job? = null
    private var downloadWorkersJob: Job? = null
    private val downloadWorkersStarted = AtomicBoolean(false)
    private val downloadQueue = Channel<DownloadRequest>(Channel.UNLIMITED)
    private val downloadRequested = ConcurrentHashMap<Int, Boolean>()
    private val activeDownloadRequests = ConcurrentHashMap<Int, Long>()
    private val downloadRequestIds = AtomicLong(0L)
    private val visibleFileIds = ConcurrentHashMap<Int, Boolean>()
    private val downloadKinds = ConcurrentHashMap<Int, DownloadKind>()
    private val failedDownloads = ConcurrentHashMap<Int, Boolean>()

    override fun start() {
        if (closeRequested.get() || logoutInProgress.get()) return
        if (started.get() && mutableState.value.status != TdlibStatus.CLOSED) return
        if (!initializing.compareAndSet(false, true)) return
        started.set(true)
        parametersSent.set(false)
        databaseEncryptionReady.set(false)
        databaseKey = null
        useLegacyDatabaseKey = false
        databaseDirectoryHasFiles = false
        readyHandledForClient = null
        mutableState.value = TdlibState(status = TdlibStatus.STARTING)
        scope.launch {
            try {
                initialize()
            } finally {
                initializing.set(false)
            }
        }
    }

    private suspend fun initialize() {
        val apiId = config.apiId
        when {
            apiId == null || apiId <= 0 -> {
                fail("Add a valid telegram.api_id to the ignored local.properties file.")
                return
            }
            config.apiHash.isBlank() -> {
                fail("Add telegram.api_hash to the ignored local.properties file.")
                return
            }
        }

        try {
            // Let the previous receive loop finish before creating a client after logout.
            receiveJob?.join()
            receiveJob = null
            // JsonClient also loads this library in its static initializer. Loading it here
            // lets us catch a missing/incompatible ABI before touching any native method.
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

    private fun prepareDatabaseKey() {
        val databaseDirectory = context.getDir("tdlib", Context.MODE_PRIVATE)
        databaseDirectoryHasFiles = databaseKeyStore.databaseDirectoryHasFiles(databaseDirectory)
        val hadStoredKey = databaseKeyStore.hasStoredKey()
        databaseKey = databaseKeyStore.getOrCreateEncodedKey()
        // A database created by an older version has no wrapped key. Open it once with the
        // legacy empty key, then immediately re-key it. If that cannot be completed, stay locked.
        useLegacyDatabaseKey = databaseDirectoryHasFiles && !hadStoredKey
        databaseEncryptionReady.set(!useLegacyDatabaseKey)
    }

    private suspend fun receiveLoop(id: Int) {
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

    private fun dispatchUpdate(update: JSONObject, id: Int) {
        val extra = update.optString("@extra", "")
        if (extra.isNotEmpty()) {
            val pending = pendingRequests[extra]
            if (update.optString("@type", "") == "error") {
                handleError(update, id, extra, pending)
            } else {
                pendingRequests.remove(extra)?.result?.complete(update)
            }
            return
        }

        when (update.optString("@type", "")) {
            "updateAuthorizationState" ->
                handleAuthorization(update.getJSONObject("authorization_state"), id)
            "updateNewMessage" -> update.optJSONObject("message")?.let(::onNewMessage)
            "updateMessageContent", "updateMessageEdited" -> {
                val chatId = update.optLong("chat_id", 0L)
                val messageId = update.optLong("message_id", 0L)
                onMessageChanged(chatId, messageId)
            }
            "updateDeleteMessages" -> onMessagesDeleted(update)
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

    private fun handleAuthorization(authorization: JSONObject, id: Int) {
        val type = authorization.optString("@type", "")

        // Parameters must still be sent while a legacy database is being migrated. Every other
        // active authorization state is held until the database is encrypted and re-keyed.
        if (type == "authorizationStateWaitTdlibParameters") {
            mutableState.value = TdlibState(
                status = TdlibStatus.WAITING_FOR_PARAMETERS,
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
                mutableState.value = TdlibState(status = TdlibStatus.STARTING)
            }
            return
        }

        val preserveError = mutableState.value.status == TdlibStatus.ERROR &&
            !logoutInProgress.get()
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
            )
        }

        when (type) {
            "authorizationStateReady" -> {
                if (!preserveError && readyHandledForClient != id) {
                    readyHandledForClient = id
                    ensureDownloadWorkers()
                    syncChannel()
                }
            }
            "authorizationStateLoggingOut" -> {
                resetDownloadWorkers()
                syncJob?.cancel()
            }
            "authorizationStateClosed" -> {
                clientId = null
                channelId = null
                syncJob?.cancel()
                syncJob = null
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

    private fun sendParameters(id: Int) {
        val apiId = config.apiId ?: return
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
            .put("api_hash", config.apiHash)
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

    private suspend fun refreshAuthorizationState(id: Int) {
        if (clientId != id) return
        val authorization = request(id, JSONObject().put("@type", "getAuthorizationState"))
        if (clientId == id) handleAuthorization(authorization, id)
    }

    private fun failDatabaseEncryption(id: Int) {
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

    private fun sendFireAndForget(
        id: Int,
        body: JSONObject,
        reportErrors: Boolean = true,
        allowFloodWait: Boolean = true,
    ) {
        scope.launch {
            try {
                request(id, body, allowFloodWait = allowFloodWait)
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

    private suspend fun request(
        id: Int,
        body: JSONObject,
        allowFloodWait: Boolean = true,
    ): JSONObject {
        if (closeRequested.get()) throw CancellationException("TDLib is closing")
        val extra = "request-${requestIds.incrementAndGet()}"
        val pending = PendingRequest(
            body = body.put("@extra", extra).toString(),
            result = CompletableDeferred(),
            allowFloodWait = allowFloodWait,
        )
        pendingRequests[extra] = pending
        try {
            JsonClient.send(id, pending.body)
        } catch (error: Exception) {
            pendingRequests.remove(extra)
            pending.result.completeExceptionally(error)
            throw error
        } catch (error: LinkageError) {
            pendingRequests.remove(extra)
            pending.result.completeExceptionally(error)
            throw error
        }
        try {
            return pending.result.await()
        } finally {
            // A cancelled caller must not leave a response or retry attached to this request.
            pendingRequests.remove(extra)
        }
    }

    private fun handleError(
        error: JSONObject,
        id: Int,
        extra: String,
        pending: PendingRequest?,
    ) {
        if (pending == null) return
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
                    pendingRequests.remove(extra)
                    pending.result.cancel()
                    return@launch
                }
                if (pendingRequests[extra] !== pending) return@launch
                pending.retryScheduled.set(false)
                try {
                    JsonClient.send(id, pending.body)
                } catch (retryError: Exception) {
                    pendingRequests.remove(extra)
                    pending.result.completeExceptionally(retryError)
                } catch (retryError: LinkageError) {
                    pendingRequests.remove(extra)
                    pending.result.completeExceptionally(retryError)
                }
            }
            return
        }

        pendingRequests.remove(extra)
        pending.result.completeExceptionally(TdlibRequestException(code, message))
    }

    private fun fail(message: String) {
        mutableState.value = TdlibState(
            status = TdlibStatus.ERROR,
            message = message,
        )
    }

    override suspend fun submitPhoneNumber(phoneNumber: String) {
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

    override suspend fun submitAuthenticationCode(code: String) {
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

    override suspend fun submitPassword(password: String) {
        require(password.isNotEmpty()) { "Enter your 2-step verification password." }
        val id = requireClient()
        request(
            id,
            JSONObject()
                .put("@type", "checkAuthenticationPassword")
                .put("password", password),
        )
    }

    override suspend fun canPostDocuments(): Boolean {
        val id = requireClient()
        val chatId = channelId ?: return false
        val chat = request(id, JSONObject().put("@type", "getChat").put("chat_id", chatId))
        return chat.optJSONObject("permissions")
            ?.optBoolean("can_send_documents", false) == true
    }

    override suspend fun uploadDocument(
        path: String,
        fileName: String,
        mimeType: String,
        onProgress: suspend (Int) -> Unit,
        onMessageSent: suspend (Long) -> Unit,
        caption: String,
        onSendStarted: suspend () -> Unit,
    ): UploadedDocument {
        val source = File(path)
        if (!source.isFile || source.length() <= 0L) {
            throw IllegalArgumentException("The selected photo is not a readable file.")
        }
        val id = requireClient()
        val chatId = channelId
            ?: throw IllegalStateException("Resolve the channel before starting a backup.")
        val chat = request(id, JSONObject().put("@type", "getChat").put("chat_id", chatId))
        val canPost = chat.optJSONObject("permissions")
            ?.optBoolean("can_send_documents", false) == true
        if (!canPost) {
            throw SecurityException("This channel does not grant document posting permission.")
        }

        // v1.8.72 wraps inputFileLocal in inputDocument; using the older direct form silently
        // produces an invalid request. A null thumbnail and disabled type detection keep this an
        // original document upload rather than Telegram's compressed messagePhoto representation.
        val inputDocument = JSONObject()
            .put("@type", "inputDocument")
            .put(
                "document",
                JSONObject().put("@type", "inputFileLocal").put("path", source.absolutePath),
            )
            .put("thumbnail", JSONObject.NULL)
            .put("disable_content_type_detection", true)
        val content = JSONObject()
            .put("@type", "inputMessageDocument")
            .put("document", inputDocument)
            .put(
                "caption",
                JSONObject()
                    .put("@type", "formattedText")
                    .put("text", caption.ifBlank { fileName.ifBlank { source.name } })
                    .put("entities", org.json.JSONArray()),
            )
        // Persist the attempt immediately before the native send. A crash after this callback is
        // recoverable through the caption marker and TDLib's local outgoing-message database.
        onSendStarted()
        val response = request(
            id,
            JSONObject()
                .put("@type", "sendMessage")
                .put("chat_id", chatId)
                .put("topic_id", JSONObject.NULL)
                .put("reply_to", JSONObject.NULL)
                .put("options", JSONObject.NULL)
                .put("reply_markup", JSONObject.NULL)
                .put("input_message_content", content),
            // Never automatically repeat a send after an ambiguous flood/network response.
            allowFloodWait = false,
        )
        val messageId = response.optLong("id", 0L)
        if (messageId == 0L) throw IllegalStateException("TDLib did not return an uploaded message ID.")
        onMessageSent(messageId)
        return awaitVerifiedDocument(
            id, chatId, messageId, source.length(), mimeType, onProgress, onMessageSent,
        )
    }

    override suspend fun findUploadedDocument(
        idempotencyToken: String,
        expectedSize: Long,
        onProgress: suspend (Int) -> Unit,
        onMessageSent: suspend (Long) -> Unit,
    ): UploadedDocument? {
        require(idempotencyToken.isNotBlank()) { "A backup idempotency token is required." }
        val id = requireClient()
        val chatId = channelId
            ?: throw IllegalStateException("Resolve the channel before recovering a document.")

        // TDLib's message database restores interrupted sends. only_local also sees an outgoing
        // temporary message before it becomes searchable on the server.
        val localResponse = request(
            id,
            JSONObject()
                .put("@type", "getChatHistory")
                .put("chat_id", chatId)
                .put("from_message_id", 0L)
                .put("offset", 0)
                .put("limit", 100)
                .put("only_local", true),
        )
        val localCandidates = backupCandidates(
            localResponse.optJSONArray("messages")?.messages().orEmpty(),
            chatId,
            idempotencyToken,
        )
        val localCandidate = selectBackupCandidate(localCandidates)
        if (localCandidate != null && !isFailedBackupMessage(localCandidate)) {
            return recoverBackupDocument(
                id, chatId, localCandidate, expectedSize, onProgress, onMessageSent,
            )
        }

        val searchResponse = request(
            id,
            JSONObject()
                .put("@type", "searchChatMessages")
                .put("chat_id", chatId)
                .put("topic_id", JSONObject.NULL)
                .put("query", idempotencyToken)
                .put("sender_id", JSONObject.NULL)
                .put("from_message_id", 0L)
                .put("offset", 0)
                .put("limit", 100)
                .put("filter", JSONObject.NULL),
        )
        val found = searchResponse.optJSONArray("messages")?.messages().orEmpty()
        if (found.size >= 100) {
            // Failing closed is intentional: a truncated search must never authorize a new send.
            throw IllegalStateException("Too many possible backup matches; reconciliation is required.")
        }
        var remoteCandidates = backupCandidates(found, chatId, idempotencyToken)
        if (remoteCandidates.isEmpty()) {
            // This method explicitly searches document file names and captions. It is global, so
            // retain the same chat and exact-marker filters as the chat-scoped search above.
            val outgoingResponse = request(
                id,
                JSONObject()
                    .put("@type", "searchOutgoingDocumentMessages")
                    .put("query", idempotencyToken)
                    .put("limit", 100),
            )
            val outgoing = outgoingResponse.optJSONArray("messages")?.messages().orEmpty()
            if (outgoing.size >= 100) {
                throw IllegalStateException("Too many possible backup matches; reconciliation is required.")
            }
            remoteCandidates = backupCandidates(outgoing, chatId, idempotencyToken)
        }
        val remoteCandidate = selectBackupCandidate(remoteCandidates)
        val candidate = when {
            remoteCandidate != null && !isFailedBackupMessage(remoteCandidate) -> remoteCandidate
            localCandidate != null -> localCandidate
            else -> remoteCandidate
        }
        if (candidate != null) {
            return recoverBackupDocument(
                id, chatId, candidate, expectedSize, onProgress, onMessageSent,
            )
        }
        return null
    }

    private fun backupCandidates(
        messages: List<JSONObject>,
        chatId: Long,
        idempotencyToken: String,
    ): List<JSONObject> = messages.filter { message ->
        if (message.optLong("chat_id", 0L) != chatId) return@filter false
        val content = message.optJSONObject("content") ?: return@filter false
        if (content.optString("@type", "") != "messageDocument") return@filter false
        val caption = content.optJSONObject("caption")?.optString("text", "").orEmpty()
        backupIdempotencyTokenFromCaption(caption) == idempotencyToken
    }

    private fun selectBackupCandidate(candidates: List<JSONObject>): JSONObject? {
        val usable = candidates.filterNot(::isFailedBackupMessage)
        if (usable.size > 1) {
            throw IllegalStateException("Multiple documents match the backup marker; reconciliation is required.")
        }
        return usable.firstOrNull() ?: candidates.firstOrNull()
    }

    private fun isFailedBackupMessage(message: JSONObject): Boolean =
        message.optJSONObject("sending_state")?.optString("@type", "") ==
            "messageSendingStateFailed"

    private suspend fun recoverBackupDocument(
        id: Int,
        chatId: Long,
        candidate: JSONObject,
        expectedSize: Long,
        onProgress: suspend (Int) -> Unit,
        onMessageSent: suspend (Long) -> Unit,
    ): UploadedDocument {
        val messageId = candidate.optLong("id", 0L)
        if (messageId == 0L) throw IllegalStateException("TDLib returned a message without an ID.")
        if (isFailedBackupMessage(candidate)) {
            val state = candidate.optJSONObject("sending_state")
            if (state?.optBoolean("can_retry", false) != true) {
                throw IllegalStateException("TDLib cannot retry the interrupted document automatically.")
            }
            if (state.optBoolean("need_another_sender", false) ||
                state.optBoolean("need_another_reply_quote", false) ||
                state.optBoolean("need_drop_reply", false) ||
                state.optLong("required_paid_message_star_count", 0L) != 0L ||
                state.optDouble("retry_after", 0.0) > 0.0
            ) {
                throw IllegalStateException("TDLib requires new send options before retrying this document.")
            }
            val failure = state.optJSONObject("error")?.optString("message", "").orEmpty().uppercase()
            if (listOf("NETWORK", "TIMEOUT", "CONNECTION", "UNAVAILABLE", "FLOOD_WAIT").any {
                    failure.contains(it)
                }
            ) {
                throw IllegalStateException("The interrupted send has an ambiguous network result; reconcile manually.")
            }
            // resendMessages replaces the failed temporary message; it does not create a second
            // posted copy. Do not automatically repeat this request after an ambiguous response.
            val response = request(
                id,
                JSONObject()
                    .put("@type", "resendMessages")
                    .put("chat_id", chatId)
                    .put("message_ids", org.json.JSONArray(listOf(messageId)))
                    .put("quote", JSONObject.NULL)
                    .put("paid_message_star_count", 0L),
                allowFloodWait = false,
            )
            val resent = response.optJSONArray("messages")?.messages()?.firstOrNull()
                ?: throw IllegalStateException("TDLib did not return the resent document.")
            val resentId = resent.optLong("id", 0L)
            if (resentId == 0L) throw IllegalStateException("TDLib returned an invalid resent message ID.")
            if (resentId != 0L) onMessageSent(resentId)
            return awaitVerifiedDocument(
                id, chatId, resentId, expectedSize, "", onProgress, onMessageSent,
            )
        }
        if (messageId != 0L) onMessageSent(messageId)
        return awaitVerifiedDocument(
            id, chatId, messageId, expectedSize, "", onProgress, onMessageSent,
        )
    }

    override suspend fun verifyDocument(messageId: Long, expectedSize: Long): UploadedDocument {
        val id = requireClient()
        val chatId = channelId
            ?: throw IllegalStateException("Resolve the channel before verifying a document.")
        return awaitVerifiedDocument(id, chatId, messageId, expectedSize, "", {})
    }

    private suspend fun awaitVerifiedDocument(
        id: Int,
        chatId: Long,
        messageId: Long,
        expectedSize: Long,
        mimeType: String,
        onProgress: suspend (Int) -> Unit,
        onMessageResolved: suspend (Long) -> Unit = {},
    ): UploadedDocument {
        require(expectedSize > 0L) { "A positive source size is required for verification." }
        var resolvedMessageId = messageId
        var notifiedMessageId = if (isPersistentTdlibMessageId(messageId)) messageId else 0L
        val deadline = System.currentTimeMillis() + 300_000L
        while (System.currentTimeMillis() < deadline) {
            val message = try {
                request(
                    id,
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", resolvedMessageId),
                )
            } catch (error: TdlibRequestException) {
                // A temporary outgoing ID can be unresolved until TDLib assigns the server ID.
                if (!isPersistentTdlibMessageId(resolvedMessageId) && error.code == 404) {
                    delay(1_000L)
                    continue
                }
                throw error
            }
            val actualMessageId = message.optLong("id", resolvedMessageId)
            val actualIsPersistent = isPersistentTdlibMessageId(actualMessageId)
            if (actualMessageId != 0L &&
                (actualIsPersistent || !isPersistentTdlibMessageId(resolvedMessageId))
            ) {
                resolvedMessageId = actualMessageId
            }
            if (actualIsPersistent && notifiedMessageId != actualMessageId) {
                onMessageResolved(actualMessageId)
                notifiedMessageId = actualMessageId
            }
            val sendingState = message.optJSONObject("sending_state")?.optString("@type", "")
            if (sendingState == "messageSendingStateFailed") {
                throw IllegalStateException("TDLib could not send the document.")
            }
            val file = message.optJSONObject("content")
                ?.optJSONObject("document")
                ?.optJSONObject("document")
            val remote = file?.optJSONObject("remote")
            val remoteId = remote?.optString("unique_id", "").orEmpty()
            val remoteComplete = remote?.optBoolean("is_uploading_completed", false) == true
            val uploadedSize = remote?.optLong("uploaded_size", 0L) ?: 0L
            val fileSize = file?.optLong("size", 0L) ?: 0L
            val progressBytes = if (uploadedSize > 0L) uploadedSize else if (remoteComplete) fileSize else 0L
            if (progressBytes > 0L) {
                onProgress(((progressBytes.toDouble() / expectedSize.coerceAtLeast(1L)) * 100).toInt()
                    .coerceIn(5, 99))
            }
            val sizeMatches = (uploadedSize > 0L || fileSize > 0L) &&
                (uploadedSize <= 0L || uploadedSize == expectedSize) &&
                (fileSize <= 0L || fileSize == expectedSize)
            if (remoteComplete && remoteId.isNotEmpty() && sizeMatches && actualIsPersistent) {
                return UploadedDocument(
                    messageId = actualMessageId,
                    fileId = file?.optInt("id", 0) ?: 0,
                    remoteFileId = remoteId,
                    byteCount = if (fileSize > 0L) fileSize else uploadedSize,
                )
            }
            delay(1_000L)
        }
        throw IllegalStateException(
            "The document upload could not be verified; the local file was kept. " +
                "Expected $expectedSize bytes${if (mimeType.isBlank()) "" else " ($mimeType)"}.",
        )
    }

    override suspend fun deleteChannelMessages(chatId: Long, messageIds: List<Long>) {
        if (chatId == 0L || messageIds.isEmpty()) return
        val id = requireClient()
        // Check every message before issuing one revoke request, avoiding a partially approved
        // batch when one message is not deletable for all users. Missing messages are already
        // gone remotely and must not be sent back in the deleteMessages batch.
        val deletableIds = mutableListOf<Long>()
        for (messageId in messageIds) {
            val message = try {
                request(
                    id,
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", messageId),
                )
            } catch (error: TdlibRequestException) {
                if (error.code == 404) continue
                throw error
            }
            if (message.optBoolean("can_be_deleted_for_all_users", false) != true) {
                throw SecurityException("A channel message cannot be deleted for all users.")
            }
            deletableIds += messageId
        }
        if (deletableIds.isEmpty()) return
        request(
            id,
            JSONObject()
                .put("@type", "deleteMessages")
                .put("chat_id", chatId)
                .put("message_ids", org.json.JSONArray(deletableIds))
                .put("revoke", true),
        )
    }

    override suspend fun downloadOriginal(fileId: Int): String? {
        if (fileId == 0) return null
        return downloadFileById(requireClient(), fileId, updateGallery = true)
    }

    override suspend fun downloadOriginalByRemoteId(remoteFileId: String): String? {
        require(remoteFileId.isNotBlank()) { "A remote file ID is required." }
        val id = requireClient()
        val file = request(
            id,
            JSONObject()
                .put("@type", "getRemoteFile")
                .put("remote_file_id", remoteFileId)
                .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
        )
        return downloadFileById(id, file.optInt("id", 0), updateGallery = true)
    }

    override suspend fun uploadSavedMessagesArchive(
        path: String,
        archiveId: String,
        sha256: String,
    ): SavedMessagesArchive {
        val source = File(path)
        require(source.isFile && source.length() > 0L) { "The portable archive is not readable." }
        val marker = PortableArchiveCodec.caption(archiveId, sha256)
        require(PortableArchiveCodec.sha256(source) == sha256) {
            "The local archive hash changed before upload."
        }
        val id = requireClient()
        val chatId = savedMessagesChatId(id)
        val inputDocument = JSONObject()
            .put("@type", "inputDocument")
            .put(
                "document",
                JSONObject().put("@type", "inputFileLocal").put("path", source.absolutePath),
            )
            .put("thumbnail", JSONObject.NULL)
            .put("disable_content_type_detection", true)
        val content = JSONObject()
            .put("@type", "inputMessageDocument")
            .put("document", inputDocument)
            .put(
                "caption",
                JSONObject()
                    .put("@type", "formattedText")
                    .put("text", marker)
                    .put("entities", org.json.JSONArray()),
            )
        val response = request(
            id,
            JSONObject()
                .put("@type", "sendMessage")
                .put("chat_id", chatId)
                .put("topic_id", JSONObject.NULL)
                .put("reply_to", JSONObject.NULL)
                .put("options", JSONObject.NULL)
                .put("reply_markup", JSONObject.NULL)
                .put("input_message_content", content),
            allowFloodWait = false,
        )
        val messageId = response.optLong("id", 0L)
        if (messageId == 0L) throw IllegalStateException("TDLib did not return a Saved Messages ID.")
        val uploaded = awaitVerifiedDocument(
            id = id,
            chatId = chatId,
            messageId = messageId,
            expectedSize = source.length(),
            mimeType = "application/zip",
            onProgress = {},
            onMessageResolved = {},
        )
        val sent = request(
            id,
            JSONObject().put("@type", "getMessage").put("chat_id", chatId).put("message_id", uploaded.messageId),
        )
        val saved = savedArchiveFromMessage(sent, expectedChatId = chatId)
            ?: throw IllegalStateException("The Saved Messages marker could not be verified.")
        require(saved.reference.archiveId == archiveId && saved.reference.sha256 == sha256) {
            "The uploaded Saved Messages marker does not match the archive."
        }
        return saved.copy(
            byteCount = if (saved.byteCount > 0L) saved.byteCount else source.length(),
            remoteFileId = uploaded.remoteFileId.ifEmpty { saved.remoteFileId },
        )
    }

    override suspend fun listSavedMessagesArchives(): List<SavedMessagesArchive> {
        val id = requireClient()
        val chatId = savedMessagesChatId(id)
        val found = linkedMapOf<Long, SavedMessagesArchive>()
        paginateGetChatHistory(
            fetchPage = { cursor ->
                request(
                    id,
                    JSONObject()
                        .put("@type", "getChatHistory")
                        .put("chat_id", chatId)
                        .put("from_message_id", cursor)
                        .put("offset", 0)
                        .put("limit", 100)
                        .put("only_local", false),
                ).optJSONArray("messages")?.messages().orEmpty()
            },
            messageId = { it.optLong("id", 0L) },
            onPage = { messages ->
                messages.forEach { message ->
                    savedArchiveFromMessage(message, expectedChatId = chatId)?.let {
                        found[it.messageId] = it
                    }
                }
            },
            maxPages = MAX_SAVED_HISTORY_PAGES,
        )
        return found.values.sortedByDescending { it.messageId }
    }

    override suspend fun downloadSavedMessagesArchive(archive: SavedMessagesArchive): String {
        require(archive.chatId != 0L && archive.messageId != 0L)
        val id = requireClient()
        val message = request(
            id,
            JSONObject()
                .put("@type", "getMessage")
                .put("chat_id", archive.chatId)
                .put("message_id", archive.messageId),
        )
        val saved = savedArchiveFromMessage(message, expectedChatId = archive.chatId)
            ?: throw IllegalStateException("The Saved Messages archive marker is missing or invalid.")
        require(saved.messageId == archive.messageId && saved.reference == archive.reference) {
            "The Saved Messages archive identity changed."
        }
        require(archive.byteCount <= 0L || saved.byteCount <= 0L || saved.byteCount == archive.byteCount) {
            "The Saved Messages archive size changed."
        }
        val documentFile = message.optJSONObject("content")?.optJSONObject("document")
            ?.optJSONObject("document") ?: throw IllegalStateException("The archive document is missing.")
        val fileId = documentFile.optInt("id", 0)
        val resolvedFile = if (fileId > 0) {
            documentFile
        } else {
            val remoteId = documentFile.optJSONObject("remote")?.optString("unique_id", "").orEmpty()
            require(remoteId.isNotBlank()) { "The archive has no downloadable file identity." }
            request(
                id,
                JSONObject()
                    .put("@type", "getRemoteFile")
                    .put("remote_file_id", remoteId)
                    .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
            )
        }
        val path = downloadFileById(id, resolvedFile.optInt("id", 0), updateGallery = false)
            ?: throw IllegalStateException("The Saved Messages archive could not be downloaded completely.")
        val file = File(path)
        if (archive.byteCount > 0L) require(file.length() == archive.byteCount) {
            "The downloaded archive size does not match its Saved Messages record."
        }
        require(PortableArchiveCodec.sha256(file) == archive.reference.sha256) {
            "The downloaded archive failed SHA-256 verification."
        }
        return path
    }

    private suspend fun savedMessagesChatId(id: Int): Long {
        val me = request(id, JSONObject().put("@type", "getMe"))
        val userId = me.optLong("id", 0L)
        require(userId != 0L) { "TDLib did not return the current user." }
        val chat = request(
            id,
            JSONObject()
                .put("@type", "createPrivateChat")
                .put("user_id", userId)
                .put("force", true),
        )
        return chat.optLong("id", 0L).takeIf { it != 0L }
            ?: throw IllegalStateException("TDLib did not resolve Saved Messages.")
    }

    private fun savedArchiveFromMessage(
        message: JSONObject,
        expectedChatId: Long,
    ): SavedMessagesArchive? {
        if (message.optLong("chat_id", 0L) != expectedChatId) return null
        val messageId = message.optLong("id", 0L)
        if (messageId == 0L) return null
        val content = message.optJSONObject("content") ?: return null
        if (content.optString("@type", "") != "messageDocument") return null
        val caption = content.optJSONObject("caption")?.optString("text", "").orEmpty()
        val reference = PortableArchiveCodec.parseCaption(caption) ?: return null
        val document = content.optJSONObject("document") ?: return null
        val file = document.optJSONObject("document") ?: return null
        val size = file.optLong("size", 0L).takeIf { it > 0L }
            ?: file.optLong("expected_size", 0L)
        return SavedMessagesArchive(
            chatId = expectedChatId,
            messageId = messageId,
            reference = reference,
            byteCount = size,
            remoteFileId = file.optJSONObject("remote")?.optString("unique_id", "").orEmpty(),
        )
    }

    private suspend fun downloadFileById(id: Int, fileId: Int, updateGallery: Boolean): String? {
        if (fileId <= 0) return null
        val file = request(
            id,
            JSONObject()
                .put("@type", "downloadFile")
                .put("file_id", fileId)
                .put("priority", 1)
                .put("offset", 0L)
                .put("limit", 0L)
                .put("synchronous", true),
        )
        if (updateGallery) applyFile(file, id)
        val local = file.optJSONObject("local") ?: return null
        val path = local.optString("path", "").orEmpty()
        return path.takeIf {
            local.optBoolean("is_downloading_completed", false) == true &&
                File(it).isFile && File(it).length() > 0L
        }
    }

    private fun requireClient(): Int = clientId
        ?: throw IllegalStateException("TDLib is not ready.")

    override fun syncChannel() {
        if (closeRequested.get() || logoutInProgress.get()) return
        if (syncJob?.isActive == true) return
        val id = clientId ?: return
        syncJob = scope.launch {
            try {
                if (config.inviteLink.isBlank()) {
                    throw IllegalStateException("Add telegram.invite_link to local.properties.")
                }
                mutableSyncState.value = ChannelSyncState(
                    status = ChannelSyncStatus.RESOLVING_CHANNEL,
                    indexedCount = mediaDao.count(),
                    message = "Resolving the configured channel…",
                )
                val invite = request(
                    id,
                    JSONObject()
                        .put("@type", "checkChatInviteLink")
                        .put("invite_link", config.inviteLink),
                )
                val inviteType = invite.optJSONObject("type")?.optString("@type", "")
                if (inviteType != "inviteLinkChatTypeChannel") {
                    throw IllegalStateException("The configured invite link is not for a channel.")
                }
                val accessibleChatId = ensureChannelAccess(id, invite)
                channelId = accessibleChatId
                mutableSyncState.value = ChannelSyncState(
                    status = ChannelSyncStatus.SYNCING,
                    chatId = accessibleChatId,
                    indexedCount = mediaDao.count(),
                    message = "Indexing channel photos and image documents…",
                )
                syncHistory(id, accessibleChatId)
                mutableSyncState.value = mutableSyncState.value.copy(
                    status = ChannelSyncStatus.COMPLETE,
                    message = "Channel sync complete. New posts appear automatically.",
                )
            } catch (error: CancellationException) {
                if (!closeRequested.get() && !logoutInProgress.get()) {
                    mutableSyncState.value = mutableSyncState.value.copy(
                        status = ChannelSyncStatus.IDLE,
                        message = null,
                    )
                }
                throw error
            } catch (error: Exception) {
                mutableSyncState.value = mutableSyncState.value.copy(
                    status = ChannelSyncStatus.ERROR,
                    message = error.userMessage(),
                )
            } catch (error: LinkageError) {
                mutableSyncState.value = mutableSyncState.value.copy(
                    status = ChannelSyncStatus.ERROR,
                    message = "TDLib native sync failed. Cached photos remain available.",
                )
            }
        }
    }

    /**
     * checkChatInviteLink returns chat_id=0 when the user has no access before joining.
     * Probe a visible chat first, but join directly when TDLib says no chat ID is available.
     * Only an explicit membership error from the probe causes a join attempt.
     */
    private suspend fun ensureChannelAccess(id: Int, invite: JSONObject): Long {
        val chatId = invite.optLong("chat_id", 0L)
        if (chatId != 0L) {
            try {
                // A successful search proves that history is accessible, even for an empty channel.
                request(id, historyRequest(chatId, fromMessageId = 0L, limit = 1, filter = PHOTO_FILTER))
                return chatId
            } catch (error: TdlibRequestException) {
                if (!error.requiresMembership()) throw error
            }
        }

        val result = request(
            id,
            JSONObject()
                .put("@type", "joinChatByInviteLink")
                .put("invite_link", config.inviteLink),
        )
        return when (result.optString("@type", "")) {
            "chatJoinResultSuccess" -> {
                val joinedChatId = result.optLong("chat_id", 0L)
                if (joinedChatId == 0L) {
                    throw IllegalStateException("TDLib joined the channel without returning its chat ID.")
                }
                joinedChatId
            }
            "chatJoinResultRequestSent" ->
                throw IllegalStateException("Join request sent; waiting for administrator approval.")
            "chatJoinResultGuardBotApprovalRequired" ->
                throw IllegalStateException("Guard-bot approval is required to join this channel.")
            "chatJoinResultDeclined" ->
                throw IllegalStateException("The channel join request was declined.")
            else -> throw IllegalStateException("TDLib did not confirm the channel join.")
        }
    }

    private suspend fun syncHistory(id: Int, chatId: Long) {
        for (filter in listOf(PHOTO_FILTER, DOCUMENT_FILTER)) {
            val saved = mediaDao.syncState(filter)
            if (saved?.status == "COMPLETE") {
                // Reconcile the newest page on every ready-state start without discarding the
                // persisted older-history cursor.
                fetchHistoryPage(id, chatId, filter, fromMessageId = 0L, persistCursor = false)
                continue
            }

            var cursor = saved?.nextFromMessageId ?: 0L
            val requestedCursors = mutableSetOf<Long>()
            while (true) {
                // The server can repeat an inclusive boundary. Never issue the same cursor twice.
                if (!requestedCursors.add(cursor)) break
                val page = fetchHistoryPage(
                    id = id,
                    chatId = chatId,
                    filter = filter,
                    fromMessageId = cursor,
                    persistCursor = true,
                    requestedCursors = requestedCursors,
                )
                if (page.nextFromMessageId == 0L) break
                cursor = page.nextFromMessageId
            }
        }
    }

    private suspend fun fetchHistoryPage(
        id: Int,
        chatId: Long,
        filter: String,
        fromMessageId: Long,
        persistCursor: Boolean,
        requestedCursors: Set<Long> = emptySet(),
    ): HistoryPage {
        val response = request(
            id,
            historyRequest(chatId, fromMessageId, PAGE_SIZE, filter),
        )
        val messages = response.optJSONArray("messages")?.messages().orEmpty()
        val items = messages.mapNotNull { message ->
            TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId)
        }
        val nextCursor = response.optLong("next_from_message_id", 0L)
        val cursorPosition = resolveHistoryCursor(
            nextFromMessageId = nextCursor,
            messageCount = messages.size,
            cursorAlreadyRequested = nextCursor in requestedCursors,
        )
        val complete = cursorPosition.complete
        val storedCursor = cursorPosition.nextFromMessageId
        mediaDao.saveBatch(
            chatId = chatId,
            items = items,
            filter = filter,
            nextCursor = if (persistCursor) storedCursor else null,
            complete = complete,
        )
        phase5WorkScheduler.scheduleSmartIndex()
        faceIndexingController.schedule()
        // Indexing is deliberately separate from downloading. The visible grid supplies
        // the download window so thousands of history pages do not saturate TDLib.
        val total = response.optInt("total_count", -1).takeIf { it >= 0 }
        mutableSyncState.value = mutableSyncState.value.copy(
            status = ChannelSyncStatus.SYNCING,
            chatId = chatId,
            indexedCount = mediaDao.count(),
            totalMessages = total,
            message = "Indexed ${items.size} messages from this page.",
        )
        return HistoryPage(storedCursor, messages.size)
    }

    private fun historyRequest(
        chatId: Long,
        fromMessageId: Long,
        limit: Int,
        filter: String,
    ): JSONObject = JSONObject()
        .put("@type", "searchChatMessages")
        .put("chat_id", chatId)
        .put("topic_id", JSONObject.NULL)
        .put("query", "")
        .put("sender_id", JSONObject.NULL)
        .put("from_message_id", fromMessageId)
        .put("offset", 0)
        .put("limit", limit)
        .put("filter", JSONObject().put("@type", filter))

    private fun onNewMessage(message: JSONObject) {
        scope.launch {
            try {
                indexMessage(message)
            } catch (error: Exception) {
                // A malformed live update must not stop the receive loop or background sync.
            }
        }
    }

    private fun onMessageChanged(chatId: Long, messageId: Long) {
        if (chatId == 0L || messageId == 0L || chatId != channelId) return
        scope.launch {
            try {
                val message = request(
                    requireClient(),
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", messageId),
                )
                indexMessage(message)
            } catch (error: TdlibRequestException) {
                if (error.code == 404) mediaDao.deleteMessage(chatId, messageId)
            } catch (error: Exception) {
                // The next sync/page or a subsequent update can retry this refresh.
            }
        }
    }

    private fun onMessagesDeleted(update: JSONObject) {
        val chatId = update.optLong("chat_id", 0L)
        if (chatId == 0L || chatId != channelId) return
        val ids = update.optJSONArray("message_ids")?.let { array ->
            buildList<Long> {
                for (index in 0 until array.length()) {
                    val messageId = array.optLong(index, 0L)
                    if (messageId != 0L) add(messageId)
                }
            }
        }.orEmpty()
        if (ids.isEmpty()) return
        scope.launch {
            try {
                mediaDao.deleteMessages(chatId, ids)
            } catch (error: Exception) {
                // Keep the receive loop alive; a later sync can reconcile the deletion.
            }
        }
    }

    private suspend fun indexMessage(message: JSONObject) {
        if (closeRequested.get() || logoutInProgress.get()) return
        val chatId = channelId ?: return
        if (message.optLong("chat_id", 0L) != chatId) return
        val messageId = message.optLong("id", 0L)
        if (messageId == 0L) return
        val item = TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId)
        mediaDao.saveLiveMessage(chatId, messageId, item)
        phase5WorkScheduler.scheduleSmartIndex()
        faceIndexingController.schedule()
    }

    override fun setVisibleItems(items: List<VisibleMediaDownload>) {
        if (closeRequested.get() || logoutInProgress.get()) return
        val nextItems = items.associateBy { it.mediaId }
        val previousIds = visibleFileIds.keys.toSet()
        val nextIds = visibleDownloadFileIds(nextItems.values.toList())

        visibleFileIds.clear()
        nextIds.forEach { visibleFileIds[it] = true }

        offscreenFileIds(previousIds, nextItems.values.toList()).forEach { fileId ->
            activeDownloadRequests.remove(fileId)
            downloadRequested.remove(fileId)
            downloadKinds.remove(fileId)
            failedDownloads.remove(fileId)
            cancelDownload(fileId)
        }
        nextItems.values.forEachIndexed { index, item ->
            val fullReady = item.fullPath != null && File(item.fullPath).isFile
            val thumbnailReady = item.thumbnailPath != null && File(item.thumbnailPath).isFile ||
                fullReady && item.fullFileId == item.thumbnailFileId
            val thumbnailPriority = thumbnailDownloadPriority(index)
            val fullPriority = fullDownloadPriority(index)
            if (!thumbnailReady && item.thumbnailFileId > 0) {
                enqueueDownload(item.thumbnailFileId, DownloadKind.THUMBNAIL, thumbnailPriority)
            }
            if (!fullReady && item.fullFileId > 0 && item.fullFileId != item.thumbnailFileId) {
                enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority)
            } else if (!fullReady && item.fullFileId > 0) {
                // A photo with only one size uses the same file for both stages.
                enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority)
            }
        }
    }

    private fun enqueueDownload(fileId: Int, kind: DownloadKind, priority: Int) {
        if (closeRequested.get() || logoutInProgress.get() || fileId <= 0) return
        if (!visibleFileIds.containsKey(fileId) || failedDownloads.containsKey(fileId)) return
        downloadKinds[fileId] = kind
        if (downloadRequested.putIfAbsent(fileId, true) != null) return
        val requestId = downloadRequestIds.incrementAndGet()
        activeDownloadRequests[fileId] = requestId
        if (downloadQueue.trySend(DownloadRequest(fileId, kind, priority, requestId)).isFailure) {
            activeDownloadRequests.remove(fileId, requestId)
            downloadRequested.remove(fileId)
        }
    }

    private fun clearDownloadRequest(fileId: Int, requestId: Long) {
        if (activeDownloadRequests.remove(fileId, requestId)) {
            downloadRequested.remove(fileId)
        }
    }

    private fun cancelDownload(fileId: Int) {
        val id = clientId ?: return
        // v1.8.72: false also stops requests already sent to the server; true would only
        // cancel work that has not started yet.
        sendFireAndForget(
            id,
            JSONObject()
                .put("@type", "cancelDownloadFile")
                .put("file_id", fileId)
                .put("only_if_pending", false),
            reportErrors = false,
            allowFloodWait = false,
        )
    }

    private fun resetDownloadWorkers() {
        downloadWorkersJob?.cancel()
        downloadWorkersJob = null
        downloadWorkersStarted.set(false)
        activeDownloadRequests.clear()
        downloadRequested.clear()
        downloadKinds.clear()
        failedDownloads.clear()
        visibleFileIds.clear()
        while (downloadQueue.tryReceive().isSuccess) {
            // Discard work belonging to the closed TDLib session.
        }
    }

    private fun ensureDownloadWorkers() {
        // Called only after authorizationStateReady; visible items may queue earlier safely.
        if (!downloadWorkersStarted.compareAndSet(false, true)) return
        downloadWorkersJob = scope.launch {
            repeat(3) {
                launch {
                    for (download in downloadQueue) {
                        val requestId = download.requestId
                        // A stale queue entry must not clear or fail a newer request for the same file.
                        if (activeDownloadRequests[download.fileId] != requestId) continue
                        val id = clientId
                        if (id == null || !visibleFileIds.containsKey(download.fileId) ||
                            downloadRequested[download.fileId] != true
                        ) {
                            clearDownloadRequest(download.fileId, requestId)
                            continue
                        }
                        try {
                            // A bounded synchronous worker makes completion deterministic. The
                            // visibility and generation checks drop stale work after a fast fling.
                            val file = request(
                                id,
                                JSONObject()
                                    .put("@type", "downloadFile")
                                    .put("file_id", download.fileId)
                                    .put("priority", download.priority)
                                    .put("offset", 0L)
                                    .put("limit", 0L)
                                    .put("synchronous", true),
                            )
                            applyFile(file, id)
                            clearDownloadRequest(download.fileId, requestId)
                        } catch (error: CancellationException) {
                            clearDownloadRequest(download.fileId, requestId)
                            if (!currentCoroutineContext().isActive) return@launch
                        } catch (error: Exception) {
                            val stillCurrent = activeDownloadRequests[download.fileId] == requestId
                            clearDownloadRequest(download.fileId, requestId)
                            if (stillCurrent && visibleFileIds.containsKey(download.fileId) &&
                                clientId == id && !logoutInProgress.get() && !closeRequested.get()
                            ) {
                                failedDownloads[download.fileId] = true
                                when (downloadKinds[download.fileId] ?: download.kind) {
                                    DownloadKind.THUMBNAIL -> mediaDao.markThumbnailDownloadFailed(
                                        download.fileId,
                                        DownloadState.FAILED,
                                    )
                                    DownloadKind.FULL -> mediaDao.markDownloadFailed(
                                        download.fileId,
                                        DownloadState.FAILED,
                                    )
                                }
                            }
                        } catch (error: LinkageError) {
                            clearDownloadRequest(download.fileId, requestId)
                        }
                    }
                }
            }
        }
    }

    private fun onFileUpdated(file: JSONObject, clientId: Int) {
        scope.launch {
            try {
                applyFile(file, clientId)
            } catch (error: Exception) {
                // A single malformed file update must not terminate the receive loop.
            }
        }
    }

    private suspend fun applyFile(file: JSONObject, expectedClientId: Int) {
        if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return
        val fileId = file.optInt("id", 0)
        val remoteId = file.optJSONObject("remote")?.optString("unique_id", "").orEmpty()
        val fullItem = if (fileId != 0) {
            mediaDao.itemByFileId(fileId)
        } else {
            null
        } ?: if (remoteId.isNotEmpty()) {
            mediaDao.itemByRemoteFileId(remoteId)
        } else {
            null
        }
        val thumbnailItem = if (fileId != 0) {
            mediaDao.itemByThumbnailFileId(fileId)
        } else {
            null
        } ?: if (remoteId.isNotEmpty()) {
            mediaDao.itemByThumbnailRemoteFileId(remoteId)
        } else {
            null
        }
        if (fullItem == null && thumbnailItem == null) return
        val fullNativeMatch = fullItem?.let { fileId != 0 && it.tdlibFileId == fileId } == true
        val thumbnailNativeMatch = thumbnailItem?.let {
            fileId != 0 && it.thumbnailFileId == fileId
        } == true
        val local = file.optJSONObject("local") ?: return
        val path = local.optString("path", "").takeIf { it.isNotEmpty() }
        val completed = local.optBoolean("is_downloading_completed", false)
        val active = local.optBoolean("is_downloading_active", false)

        fullItem?.let { item ->
            when {
                completed && path != null -> {
                    val dimensions = readDimensions(path, item.mimeType)
                    if (fullNativeMatch) {
                        mediaDao.updateDownload(
                            fileId, path, DownloadState.DOWNLOADED,
                            dimensions.first, dimensions.second,
                        )
                    } else if (remoteId.isNotEmpty()) {
                        mediaDao.updateDownloadByRemoteId(
                            remoteId, path, DownloadState.DOWNLOADED,
                            dimensions.first, dimensions.second,
                        )
                    }
                }
                active -> {
                    val currentPath = path ?: item.localPath
                    if (fullNativeMatch) {
                        mediaDao.updateDownload(
                            fileId, currentPath, DownloadState.DOWNLOADING, 0, 0,
                        )
                    } else if (remoteId.isNotEmpty()) {
                        mediaDao.updateDownloadByRemoteId(
                            remoteId, currentPath, DownloadState.DOWNLOADING, 0, 0,
                        )
                    }
                }
            }
        }
        thumbnailItem?.let { item ->
            when {
                completed && path != null -> {
                    val dimensions = readDimensions(path, item.mimeType)
                    if (thumbnailNativeMatch) {
                        mediaDao.updateThumbnailDownload(
                            fileId, path, DownloadState.DOWNLOADED,
                            dimensions.first, dimensions.second,
                        )
                    } else if (remoteId.isNotEmpty()) {
                        mediaDao.updateThumbnailDownloadByRemoteId(
                            remoteId, path, DownloadState.DOWNLOADED,
                            dimensions.first, dimensions.second,
                        )
                    }
                }
                active -> {
                    val currentPath = path ?: item.thumbnailPath
                    if (thumbnailNativeMatch) {
                        mediaDao.updateThumbnailDownload(
                            fileId, currentPath, DownloadState.DOWNLOADING, 0, 0,
                        )
                    } else if (remoteId.isNotEmpty()) {
                        mediaDao.updateThumbnailDownloadByRemoteId(
                            remoteId, currentPath, DownloadState.DOWNLOADING, 0, 0,
                        )
                    }
                }
            }
        }
        if (completed) {
            // Face indexing is independent of the Phase 7 smart index and is a no-op unless
            // the user opted in and installed a verified model.
            if (fullItem != null && path != null) faceIndexingController.schedule()
            fullItem?.let { item ->
                if (item.smartStatus != "INDEXED" && item.smartStatus != "INDEXING" && path != null) {
                    // A newly available file can revive a missing/skipped row. Do not erase the
                    // durable attempt/backoff state of an ordinary FAILED row on every download.
                    if (item.smartStatus == "SKIPPED") {
                        mediaDao.markSmartIndexPending(item.id)
                    }
                    phase5WorkScheduler.scheduleSmartIndex()
                }
            }
            downloadRequested.remove(fileId)
            failedDownloads.remove(fileId)
            fullItem?.let { item ->
                if (item.tdlibFileId != 0) {
                    downloadRequested.remove(item.tdlibFileId)
                    failedDownloads.remove(item.tdlibFileId)
                }
            }
            thumbnailItem?.let { item ->
                if (item.thumbnailFileId != 0) {
                    downloadRequested.remove(item.thumbnailFileId)
                    failedDownloads.remove(item.thumbnailFileId)
                }
            }
        }
    }

    private fun readDimensions(path: String, mimeType: String): Pair<Int, Int> {
        if (!mimeType.startsWith("image/") || !File(path).isFile) return 0 to 0
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            options.outWidth to options.outHeight
        } catch (error: Exception) {
            0 to 0
        }
    }

    private fun clearCacheAfterLogout() {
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

    override fun logout() {
        if (!logoutInProgress.compareAndSet(false, true)) return
        syncJob?.cancel()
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

    override fun close() {
        if (!closeRequested.compareAndSet(false, true)) return
        syncJob?.cancel()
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

    private fun Throwable.userMessage(): String = when (this) {
        is TdlibRequestException -> when (code) {
            401 -> "The secure database session could not be unlocked."
            420, 429 -> "Too many requests. Try again later."
            else -> "TDLib could not complete this request. Try again."
        }
        else -> "TDLib could not complete this request. Try again."
    }

    private enum class DownloadKind {
        FULL,
        THUMBNAIL,
    }

    private data class DownloadRequest(
        val fileId: Int,
        val kind: DownloadKind,
        val priority: Int,
        val requestId: Long,
    )

    private data class HistoryPage(
        val nextFromMessageId: Long,
        val messageCount: Int,
    )

    private class PendingRequest(
        val body: String,
        val result: CompletableDeferred<JSONObject>,
        val allowFloodWait: Boolean,
    ) {
        val retryScheduled = AtomicBoolean(false)
    }

    private class TdlibRequestException(
        val code: Int,
        val tdMessage: String,
    ) : Exception("TDLib could not complete this request.") {
        fun requiresMembership(): Boolean {
            if (code != 400 && code != 403) return false
            return listOf(
                "Can't access the chat",
                "CHAT_PRIVATE",
                "USER_NOT_PARTICIPANT",
                "CHAT_NOT_INVITED",
            ).any { tdMessage.contains(it) }
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val PHOTO_FILTER = "searchMessagesFilterPhoto"
        const val DOCUMENT_FILTER = "searchMessagesFilterDocument"
        const val MAX_SAVED_HISTORY_PAGES = 100
    }
}
