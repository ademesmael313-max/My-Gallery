package com.mygallery.tdlib

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.mygallery.backup.ChannelSyncWorker
import com.mygallery.backup.Phase5WorkScheduler
import com.mygallery.core.backup.backupIdempotencyTokenFromCaption
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.PortableArchiveCodec
import com.mygallery.core.people.FaceIndexingController
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.ChannelSyncStatus
import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.FloodWaitPolicy
import com.mygallery.core.tdlib.encodeRequestedCursors
import com.mygallery.core.tdlib.isExpectedRemoteFile
import com.mygallery.core.tdlib.isExpectedRemoteUniqueFile
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isLegacyNumericRemoteUniqueIdentity
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity
import com.mygallery.core.tdlib.isValidRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.core.tdlib.isReconciliationCursorAmbiguous
import com.mygallery.core.tdlib.paginateGetChatHistory
import com.mygallery.core.tdlib.parseRequestedCursors
import com.mygallery.core.tdlib.resolveReconciliationCursor
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.core.tdlib.fullDownloadPriority
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.isValidTdlibMessageId
import com.mygallery.core.tdlib.nextTdlibServerMessageId
import com.mygallery.core.tdlib.offscreenFileIds
import com.mygallery.core.tdlib.thumbnailDownloadPriority
import com.mygallery.core.tdlib.validateFileIdentityMatches
import com.mygallery.core.tdlib.visibleFileIds as visibleDownloadFileIds
import com.mygallery.core.tdlib.withoutAmbiguousFileIds
import com.mygallery.data.local.ChannelReconciledMessageEntity
import com.mygallery.data.local.ChannelReconciliationCursorEntity
import com.mygallery.data.local.FaceDataCipher
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.MediaDownloadUpdate
import com.mygallery.data.local.MediaItemEntity
import com.mygallery.data.local.PeopleDao
import com.mygallery.data.local.toMediaItem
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.drinkless.tdlib.JsonClient
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Official TDLib JSONJava implementation.
 *
 * The native library is loaded explicitly before the first JsonClient use so a missing or
 * incompatible ABI becomes TdlibState.ERROR before any native method is called.
 */
/** The v1 numeric value is not proof of a RemoteFile.unique_id or a download target. */
private fun isUnverifiedLegacyNumericIdentity(
    nativeFileId: Int,
    remoteUniqueId: String,
    remoteFileId: String,
): Boolean = remoteFileId.isEmpty() &&
    isLegacyNumericRemoteUniqueIdentity(nativeFileId, remoteUniqueId)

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
    private val reconciliationMutex = Mutex()
    /** Direct item/archive operations hold this across refresh and download, not just native send. */
    private val directDownloadMutex = Mutex()
    private val directDownloadGeneration = AtomicLong(0L)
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

    /** True only after this client has completed the TDLib ready authorization transition. */
    internal val isReady: Boolean
        get() = clientId != null && readyHandledForClient == clientId &&
            !closeRequested.get() && !logoutInProgress.get()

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
    private var syncScheduleJob: Job? = null
    private var downloadWorkersJob: Job? = null
    private val downloadWorkersStarted = AtomicBoolean(false)
    private val downloadQueue = Channel<DownloadRequest>(Channel.UNLIMITED)
    private val downloadStateLock = Any()
    private val downloadRequested = ConcurrentHashMap<Int, Boolean>()
    private val activeDownloadRequests = ConcurrentHashMap<Int, Long>()
    private val activeDownloadMedia = ConcurrentHashMap<Long, String>()
    private val activeDownloadFileIds = ConcurrentHashMap<Long, Int>()
    private val cancellingDownloadRequests = ConcurrentHashMap<Long, Boolean>()
    private val cancelRequestedDownloadRequests = ConcurrentHashMap<Long, Boolean>()
    private val downloadCancellations = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    private val cacheCleanupMediaIds = ConcurrentHashMap<String, Boolean>()
    private val downloadRequestIds = AtomicLong(0L)
    private val visibleFileIds = ConcurrentHashMap<Int, Boolean>()
    private val visibleMediaIds = ConcurrentHashMap<String, Boolean>()
    private val visibleItems = ConcurrentHashMap<String, VisibleMediaDownload>()
    private val refreshingMediaIds = ConcurrentHashMap<String, Boolean>()
    private val refreshAttemptedMediaIds = ConcurrentHashMap<String, Boolean>()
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
            if (clientId != null) {
                // Invalidate the old generation before cancelling work. Otherwise its receive loop
                // can still accept authorization and file updates while the replacement starts.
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

    private fun handleAuthorization(authorization: JSONObject, id: Int) {
        if (clientId != id) return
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

    private suspend fun request(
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

    private fun handleError(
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
        return hasDocumentPostingPermission(id, chatId)
    }

    /** Shared by the rights preview and the send boundary; ordinary member permissions do not apply. */
    private suspend fun hasDocumentPostingPermission(id: Int, chatId: Long): Boolean {
        val chat = request(id, JSONObject().put("@type", "getChat").put("chat_id", chatId))
        return supergroupAllowsDocumentPosting(chat) { supergroupId ->
            request(
                id,
                JSONObject()
                    .put("@type", "getSupergroup")
                    .put("supergroup_id", supergroupId),
            )
        }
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
        if (!hasDocumentPostingPermission(id, chatId)) {
            throw SecurityException(DOCUMENT_POSTING_PERMISSION_MESSAGE)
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
            requireClientGeneration(id)
            if (message.optLong("chat_id", 0L) != chatId) {
                throw IllegalStateException("TDLib returned a document from a different chat.")
            }
            val actualMessageId = message.optLong("id", 0L)
            if (actualMessageId == 0L) {
                throw IllegalStateException("TDLib returned a document without a message ID.")
            }
            val actualIsPersistent = isPersistentTdlibMessageId(actualMessageId)
            val temporaryToPersistent = !isPersistentTdlibMessageId(resolvedMessageId) && actualIsPersistent
            if (actualMessageId != resolvedMessageId && !temporaryToPersistent) {
                throw IllegalStateException("TDLib returned a different document message.")
            }
            if (actualIsPersistent || temporaryToPersistent) {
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
            val remoteFileId = remote?.optString("id", "").orEmpty()
            val remoteUniqueId = remote?.optString("unique_id", "").orEmpty()
            val remoteComplete = remote?.optBoolean("is_uploading_completed", false) == true
            if (remoteComplete && (!isDownloadableRemoteId(remoteFileId) ||
                    !isValidRemoteUniqueId(remoteUniqueId))
            ) {
                throw IllegalStateException("TDLib returned an incomplete or unsupported uploaded remote identity.")
            }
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
            if (remoteComplete && remoteFileId.isNotEmpty() && remoteUniqueId.isNotEmpty() &&
                sizeMatches && actualIsPersistent
            ) {
                return UploadedDocument(
                    messageId = actualMessageId,
                    fileId = file.optInt("id", 0),
                    remoteUniqueId = remoteUniqueId,
                    remoteFileId = remoteFileId,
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
        require(messageIds.all(::isPersistentTdlibMessageId)) {
            "Only persistent server message IDs can be deleted."
        }
        val id = requireClient()
        deleteChannelMessagesWithProperties(
            chatId = chatId,
            messageIds = messageIds,
            getMessage = { messageId ->
                try {
                    val message = request(
                        id,
                        JSONObject()
                            .put("@type", "getMessage")
                            .put("chat_id", chatId)
                            .put("message_id", messageId),
                    )
                    requireClientGeneration(id)
                    message
                } catch (error: TdlibRequestException) {
                    if (error.code == 404) null else throw error
                }
            },
            getMessageProperties = { messageId ->
                try {
                    val properties = request(
                        id,
                        JSONObject()
                            .put("@type", "getMessageProperties")
                            .put("chat_id", chatId)
                            .put("message_id", messageId),
                    )
                    requireClientGeneration(id)
                    properties
                } catch (error: TdlibRequestException) {
                    if (error.code == 404) null else throw error
                }
            },
            deleteMessages = { deletableIds ->
                request(
                    id,
                    JSONObject()
                        .put("@type", "deleteMessages")
                        .put("chat_id", chatId)
                        .put("message_ids", org.json.JSONArray(deletableIds))
                        .put("revoke", true),
                )
            },
        )
    }

    override suspend fun downloadOriginal(fileId: Int): String? {
        if (fileId == 0) return null
        val generation = directDownloadGeneration.get()
        return directDownloadMutex.withLock {
            requireDirectDownloadGeneration(generation)
            val items = mediaDao.itemsByFileId(fileId)
            val item = when (items.size) {
                0 -> return@withLock null
                1 -> items.single()
                else -> throw IllegalStateException("The numeric file ID is ambiguous.")
            }
            downloadOriginalResolved(item.toMediaItem())
        }
    }

    override suspend fun downloadOriginal(item: MediaItem): String? {
        val generation = directDownloadGeneration.get()
        return directDownloadMutex.withLock {
            requireDirectDownloadGeneration(generation)
            downloadOriginalResolved(item)
        }
    }

    /** The caller holds [directDownloadMutex] across the complete refresh/download operation. */
    private suspend fun downloadOriginalResolved(item: MediaItem): String? {
        if (cacheCleanupMediaIds.containsKey(item.id)) {
            throw CancellationException("This media row is being cache-cleaned.")
        }
        if (isUnverifiedLegacyNumericIdentity(
                item.tdlibFileId,
                item.remoteUniqueId,
                item.remoteFileId,
            )
        ) return null
        val portable = item.id.startsWith("portable:")
        if (portable) return downloadPortableOriginalResolved(item)
        // Edited and other local rows own their files and are never refreshed through a channel.
        if (item.isLocalCopy || item.id.startsWith("local:")) return null
        val hasChannelIdentity = item.chatId != 0L || item.messageId != 0L
        if (hasChannelIdentity &&
            (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId))
        ) return null
        val expectedRemoteFileId = item.remoteFileId.takeIf { it.isNotEmpty() }?.also {
            require(isValidRemoteId(it)) { "The cached remote file ID is malformed." }
        }
        val expectedRemoteUniqueId = item.remoteUniqueId.takeIf { it.isNotEmpty() }?.also {
            require(isValidRemoteUniqueId(it)) { "The cached remote unique ID is malformed." }
        }
        if (!hasChannelIdentity) {
            return if (expectedRemoteFileId != null) {
                downloadOriginalByRemoteIdResolved(
                    remoteFileId = expectedRemoteFileId,
                    expectedRemoteUniqueId = expectedRemoteUniqueId,
                    expectedItemId = item.id,
                )
            } else {
                downloadLegacyUniqueOriginalResolved(item)
            }
        }
        return downloadMessageOriginal(
            item,
            expectedRemoteFileId = expectedRemoteFileId,
            expectedRemoteUniqueId = expectedRemoteUniqueId,
        )
    }

    override suspend fun downloadOriginalByRemoteId(remoteFileId: String): String? {
        val generation = directDownloadGeneration.get()
        return directDownloadMutex.withLock {
            requireDirectDownloadGeneration(generation)
            downloadOriginalByRemoteIdResolved(remoteFileId)
        }
    }

    private suspend fun downloadOriginalByRemoteIdResolved(
        remoteFileId: String,
        expectedRemoteUniqueId: String? = null,
        expectedItemId: String? = null,
    ): String? {
        require(isDownloadableRemoteId(remoteFileId)) {
            "A non-URL TDLib remote.id is required for this download."
        }
        if (expectedRemoteUniqueId != null) require(isValidRemoteUniqueId(expectedRemoteUniqueId)) {
            "A valid remote unique ID is required."
        }
        val items = mediaDao.itemsByRemoteFileId(remoteFileId)
        val item = when {
            expectedItemId != null -> mediaDao.itemById(expectedItemId)
                ?: throw IllegalStateException("The expected gallery row is missing.")
            items.size == 0 -> return null
            items.size == 1 -> items.single()
            else -> throw IllegalStateException("The remote file ID is ambiguous.")
        }
        if (items.size > 1 && expectedItemId == null ||
            expectedItemId != null && items.any { it.id != item.id }
        ) {
            throw IllegalStateException("The remote file ID is ambiguous.")
        }
        if (cacheCleanupMediaIds.containsKey(item.id)) {
            throw CancellationException("This media row is being cache-cleaned.")
        }
        if (item.isLocalCopy || item.id.startsWith("local:") || item.id.startsWith("portable:")) {
            return null
        }
        if (isUnverifiedLegacyNumericIdentity(
                item.tdlibFileId,
                item.remoteUniqueId,
                item.remoteFileId,
            )
        ) return null
        if ((item.chatId != 0L || item.messageId != 0L) &&
            (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId))
        ) return null
        val uniqueId = expectedRemoteUniqueId ?: item.remoteUniqueId.takeIf { it.isNotEmpty() }
        if (uniqueId == null) return null
        if (expectedItemId != null) {
            require(item.remoteUniqueId == uniqueId) {
                "The expected gallery row has a different remote unique ID."
            }
            if (item.remoteFileId.isNotEmpty()) {
                require(item.remoteFileId == remoteFileId) {
                    "The expected gallery row has a different remote file ID."
                }
            }
        }
        if (item.chatId != 0L && item.messageId != 0L && expectedItemId == null) {
            return downloadMessageOriginal(
                item.toMediaItem(),
                expectedRemoteFileId = remoteFileId,
                expectedRemoteUniqueId = uniqueId,
            )
        }
        return downloadRemoteFileResolved(
            remoteFileId = remoteFileId,
            expectedRemoteUniqueId = uniqueId,
            expectedItemId = item.id,
            // Channel rows use downloadMessageOriginal above. This direct path is for
            // legacy/no-channel rows and must not apply an ambiguous gallery update.
            updateGallery = false,
        )
    }

    /** Resolves an old unique-only row only through an unambiguous synced channel identity. */
    private suspend fun downloadLegacyUniqueOriginalResolved(item: MediaItem): String? {
        val remoteUniqueId = item.remoteUniqueId
        if (!isValidRemoteUniqueId(remoteUniqueId)) return null
        val remoteFileId = syncedRemoteFileId(remoteUniqueId) ?: return null
        return downloadRemoteFileResolved(
            remoteFileId = remoteFileId,
            expectedRemoteUniqueId = remoteUniqueId,
            expectedItemId = item.id,
            // The synced source and this legacy row can share unique_id. Return the verified
            // bytes without applying an ambiguous gallery-row update; sync owns any later
            // durable backfill when a persistent channel message is available.
            updateGallery = false,
        )
    }

    /** Portable rows keep their bytes local; only a missing-byte request uses a remote source. */
    private suspend fun downloadPortableOriginalResolved(item: MediaItem): String? {
        val remoteUniqueId = item.remoteUniqueId.takeIf { it.isNotEmpty() }?.also {
            require(isValidRemoteUniqueId(it)) { "The portable remote unique ID is malformed." }
        }
        val archivedRemoteFileId = item.remoteFileId.takeIf { it.isNotEmpty() }?.also {
            require(isValidRemoteId(it)) { "The portable remote file ID is malformed." }
        }
        // A portable row has no channel message to refresh. Require the authenticated stable
        // identity even when a v2 manifest happens to contain only remote.id.
        if (remoteUniqueId == null) return null
        val remoteFileId = archivedRemoteFileId
            ?: syncedRemoteFileId(remoteUniqueId)
            ?: return null
        return downloadRemoteFileResolved(
            remoteFileId = remoteFileId,
            expectedRemoteUniqueId = remoteUniqueId,
            expectedItemId = item.id,
            updateGallery = false,
        )
    }

    /**
     * Returns one verified remote.id, never an arbitrary row when several remotes share a key.
     * A migrated channel row may still have a blank remote.id; refresh that exact channel message
     * so the old unique-only archive can be resolved without guessing from the native file ID.
     */
    private suspend fun syncedRemoteFileId(remoteUniqueId: String): String? {
        if (!isValidRemoteUniqueId(remoteUniqueId)) return null
        val candidates = mediaDao.itemsByRemoteUniqueId(remoteUniqueId).filter { candidate ->
            !candidate.isLocalCopy && !candidate.id.startsWith("local:") &&
                !candidate.id.startsWith("portable:") && candidate.chatId != 0L &&
                isPersistentTdlibMessageId(candidate.messageId)
        }
        // A malformed synced identity is not a reason to ignore a possible conflict. Blank IDs
        // are simply not backfill evidence; every nonblank value must be valid and agree.
        candidates.forEach { candidate ->
            require(candidate.remoteFileId.isEmpty() || isValidRemoteId(candidate.remoteFileId)) {
                "The synced channel row has a malformed remote file ID."
            }
        }
        require(candidates.size <= 1) { "The synced remote unique ID is ambiguous." }
        val candidate = candidates.singleOrNull() ?: return null
        if (candidate.remoteFileId.isNotEmpty()) {
            require(
                isPersistentRemoteFileIdentity(
                    candidate.tdlibFileId,
                    candidate.remoteFileId,
                    candidate.remoteUniqueId,
                ),
            ) { "The synced channel row has an incomplete remote identity." }
            return candidate.remoteFileId
        }

        val id = requireClient()
        // A migrated numeric value is only a matching hint. Refresh the exact channel message and
        // require the response to confirm that same unique_id before using its remote.id.
        val refreshed = refreshMessageForDownload(
            id = id,
            chatId = candidate.chatId,
            messageId = candidate.messageId,
            expectedRemoteUniqueId = remoteUniqueId,
        )
        return refreshed.remoteFileId.takeIf { isValidRemoteId(it) }
    }

    private suspend fun downloadRemoteFileResolved(
        remoteFileId: String,
        expectedRemoteUniqueId: String?,
        expectedItemId: String?,
        updateGallery: Boolean,
    ): String? {
        require(isDownloadableRemoteId(remoteFileId)) {
            "A non-URL TDLib remote.id is required for this download."
        }
        val id = requireClient()
        val file = request(
            id,
            JSONObject()
                .put("@type", "getRemoteFile")
                .put("remote_file_id", remoteFileId)
                .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
        )
        val remote = file.optJSONObject("remote")
        val actualRemoteFileId = remote?.optString("id", "").orEmpty()
        val actualRemoteUniqueId = remote?.optString("unique_id", "").orEmpty()
        if (expectedRemoteUniqueId != null) {
            require(
                isExpectedRemoteFile(
                    actualRemoteFileId,
                    remoteFileId,
                    actualRemoteUniqueId,
                    expectedRemoteUniqueId,
                ),
            ) { "TDLib resolved a different remote file identity." }
        } else {
            require(isExpectedRemoteFile(actualRemoteFileId, remoteFileId)) {
                "TDLib resolved a different remote file ID."
            }
        }
        require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
            "TDLib returned a file without a remote unique ID."
        }
        return downloadFileById(
            id = id,
            fileId = file.optInt("id", 0),
            updateGallery = updateGallery,
            expectedRemoteFileId = remoteFileId,
            expectedRemoteUniqueId = expectedRemoteUniqueId ?: actualRemoteUniqueId.takeIf { it.isNotEmpty() },
            expectedItemId = expectedItemId,
        )
    }

    override suspend fun cancelDownloadForItem(item: MediaItem) {
        // A direct item/archive operation holds this mutex from its first refresh through the
        // final native download. Waiting here prevents cache cleanup from missing that window.
        withDirectDownloadLock { cancelDownloadForItemLocked(item) }
    }

    override suspend fun <T> withCacheCleanup(items: List<MediaItem>, block: suspend () -> T): T {
        require(items.isNotEmpty()) { "Cache cleanup requires at least one stable media row." }
        val mediaIds = items.map { it.id }.toSet()
        return withDirectDownloadLock {
            // Invalidate operations which were queued behind this cleanup before allowing any
            // later direct operation to proceed.
            directDownloadGeneration.incrementAndGet()
            synchronized(downloadStateLock) {
                mediaIds.forEach { cacheCleanupMediaIds[it] = true }
            }
            try {
                items.forEach { cancelDownloadForItemLocked(it) }
                // Keep the direct-download lock and requeue suppression through both file deletion
                // and the corresponding Room update. A late worker snapshot cannot requeue here.
                block()
            } finally {
                synchronized(downloadStateLock) {
                    mediaIds.forEach { cacheCleanupMediaIds.remove(it) }
                }
            }
        }
    }

    private fun requireDirectDownloadGeneration(generation: Long) {
        if (directDownloadGeneration.get() != generation) {
            throw CancellationException("A cache cleanup invalidated this download; retry from a fresh snapshot.")
        }
    }

    /** Bounded lock acquisition; the cleanup callback itself is never interrupted by a timeout. */
    private suspend fun <T> withDirectDownloadLock(block: suspend () -> T): T {
        val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(DOWNLOAD_LOCK_TIMEOUT_MS)
        val startedAt = System.nanoTime()
        while (!directDownloadMutex.tryLock()) {
            if (System.nanoTime() - startedAt >= timeoutNanos) {
                throw IllegalStateException("A direct download did not become quiescent; cache cleanup was aborted.")
            }
            delay(50L)
        }
        try {
            return block()
        } finally {
            directDownloadMutex.unlock()
        }
    }

    private suspend fun cancelDownloadForItemLocked(item: MediaItem) {
        if (closeRequested.get() || logoutInProgress.get() || initializing.get()) {
            throw CancellationException("TDLib is closing or replacing its client; cache cleanup was aborted.")
        }
        val id = clientId
        if (id == null) {
            if (activeDownloadMedia.entries.any { it.value == item.id } ||
                downloadCancellations.size > 0
            ) {
                throw CancellationException("The TDLib client generation changed; cache cleanup was aborted.")
            }
            return
        }
        var rounds = 0
        while (true) {
            val requestIds = activeDownloadMedia.entries
                .filter { it.value == item.id }
                .map { it.key }
                .toSet()
            if (requestIds.isEmpty()) return
            rounds++
            if (rounds > MAX_DOWNLOAD_CANCELLATION_ROUNDS) {
                throw IllegalStateException("Downloads did not become quiescent; cache cleanup was aborted.")
            }
            requestIds.forEach { requestId ->
                // Use the tracked cancellation path even when this caller initiated it. The marker
                // keeps worker finally blocks from discarding ownership before native cancellation.
                val existingCancellation = downloadCancellations[requestId]
                if (existingCancellation != null) {
                    existingCancellation.await()
                } else {
                    val fileId = activeDownloadFileIds[requestId]
                    if (fileId != null && activeDownloadRequests[fileId] == requestId) {
                        cancelDownloadAndForget(fileId, requestId)
                        downloadCancellations[requestId]?.await()
                    }
                }
                if (clientId != id || closeRequested.get() || logoutInProgress.get() || initializing.get()) {
                    throw CancellationException("The TDLib client generation changed during cancellation.")
                }
                val fileId = activeDownloadFileIds[requestId]
                if (fileId == null) {
                    if (activeDownloadMedia.containsKey(requestId)) {
                        throw IllegalStateException("The download ownership handle is incomplete.")
                    }
                    return@forEach
                }
                val owner = activeDownloadRequests[fileId]
                if (owner != null && owner != requestId) {
                    throw IllegalStateException("A newer download owns the native file ID; cache cleanup was aborted.")
                }
                if (owner == requestId) {
                    // Native cancellation was not confirmed. Leave the marker in place and retry
                    // in the next bounded round rather than authorizing cache deletion.
                    return@forEach
                }
                if (!finishDownloadCancellation(fileId, requestId)) {
                    throw IllegalStateException("A newer download owns the native file ID; cache cleanup was aborted.")
                }
            }
        }
    }

    private suspend fun downloadMessageOriginal(
        item: MediaItem,
        expectedRemoteFileId: String? = null,
        expectedRemoteUniqueId: String? = null,
    ): String? {
        val id = requireClient()
        val refreshed = refreshMessageForDownload(
            id = id,
            chatId = item.chatId,
            messageId = item.messageId,
            expectedRemoteFileId = expectedRemoteFileId,
            expectedRemoteUniqueId = expectedRemoteUniqueId,
        )
        val fileId = refreshed.tdlibFileId
        val remoteFileId = refreshed.remoteFileId
        val remoteUniqueId = refreshed.remoteUniqueId
        require(isDownloadableRemoteId(remoteFileId)) {
            "TDLib returned a URL-only file; download generation is not supported."
        }
        require(isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId)) {
            "TDLib did not provide a downloadable persistent file identity."
        }
        return downloadFileById(
            id = id,
            fileId = fileId,
            updateGallery = true,
            expectedRemoteFileId = remoteFileId,
            expectedRemoteUniqueId = remoteUniqueId,
            expectedItemId = refreshed.id,
        )
    }

    /** Refreshes both file variants before any channel download, including after process death. */
    private suspend fun refreshMessageForDownload(
        id: Int,
        chatId: Long,
        messageId: Long,
        expectedRemoteFileId: String? = null,
        expectedRemoteUniqueId: String? = null,
        expectedThumbnailRemoteFileId: String? = null,
        expectedThumbnailRemoteUniqueId: String? = null,
    ): MediaItemEntity {
        require(chatId != 0L && isPersistentTdlibMessageId(messageId)) {
            "A persistent channel message identity is required."
        }
        // Capture the cached generation before network I/O. refreshMessage checks this snapshot
        // again in its transaction, so two overlapping refreshes cannot overwrite one another.
        val expectedRow = mediaDao.findMessage(chatId, messageId)
        if (expectedRow?.let {
            it.isLocalCopy || it.id.startsWith("local:") || it.id.startsWith("portable:")
        } == true
        ) {
            throw IllegalStateException("A local or portable row cannot be refreshed.")
        }
        val message = request(
            id,
            JSONObject()
                .put("@type", "getMessage")
                .put("chat_id", chatId)
                .put("message_id", messageId),
        )
        requireClientGeneration(id)
        if (message.optLong("chat_id", 0L) != chatId || message.optLong("id", 0L) != messageId) {
            throw IllegalStateException("TDLib returned a different channel message.")
        }
        val mapped = TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId)
            ?: throw IllegalStateException("The channel message is no longer a downloadable photo.")
        require(hasResolvableGalleryIdentity(mapped)) {
            "TDLib omitted a resolvable gallery file identity; the cached row was not changed."
        }
        val resolved = resolveGalleryIdentity(id, mapped)
        // Each variant is checked independently: documents may legitimately have no thumbnail.
        require(
            (expectedRemoteFileId == null ||
                isExpectedRemoteFile(resolved.remoteFileId, expectedRemoteFileId)) &&
                (expectedRemoteUniqueId == null ||
                    isExpectedRemoteUniqueFile(resolved.remoteUniqueId, expectedRemoteUniqueId)),
        ) { "The photo's remote identity changed; reconcile it again." }
        require(
            (expectedThumbnailRemoteFileId == null ||
                isExpectedRemoteFile(
                    resolved.thumbnailRemoteFileId,
                    expectedThumbnailRemoteFileId,
                )) &&
                (expectedThumbnailRemoteUniqueId == null ||
                    isExpectedRemoteUniqueFile(
                        resolved.thumbnailRemoteUniqueId,
                        expectedThumbnailRemoteUniqueId,
                    )),
        ) { "The photo's thumbnail identity changed; reconcile it again." }
        require(hasCompleteGalleryIdentity(resolved)) {
            "TDLib did not provide a complete gallery file identity; the cached row was not changed."
        }
        if (resolved.thumbnailFileId != 0 || resolved.thumbnailRemoteFileId.isNotBlank() ||
            resolved.thumbnailRemoteUniqueId.isNotBlank() || expectedThumbnailRemoteFileId != null ||
            expectedThumbnailRemoteUniqueId != null
        ) {
            require(resolved.thumbnailFileId > 0) {
                "TDLib did not resolve the requested thumbnail identity; the cached row was not changed."
            }
        }
        // The strict merge clears stale paths and identities when TDLib omits either variant.
        // Callers require a complete identity immediately before issuing downloadFile.
        requireClientGeneration(id)
        val refreshed = mediaDao.refreshMessage(
            chatId = chatId,
            messageId = messageId,
            item = resolved,
            preserveMissingIdentity = false,
            expectedRowMissing = expectedRow == null,
            expectedRowItemId = expectedRow?.id,
            expectedRowFullFileId = expectedRow?.tdlibFileId,
            expectedRowFullRemoteUniqueId = expectedRow?.remoteUniqueId,
            expectedRowThumbnailFileId = expectedRow?.thumbnailFileId,
            expectedRowThumbnailRemoteUniqueId = expectedRow?.thumbnailRemoteUniqueId,
            expectedRowFullRemoteFileId = expectedRow?.remoteFileId,
            expectedRowThumbnailRemoteFileId = expectedRow?.thumbnailRemoteFileId,
            expectedRowSnapshot = expectedRow,
        )
        requireClientGeneration(id)
        if (mediaDao.reconciliationPass(chatId)?.status == "DIRTY") syncChannel()
        failedDownloads.remove(refreshed.tdlibFileId)
        failedDownloads.remove(refreshed.thumbnailFileId)
        return refreshed
    }

    private data class ResolvedFileIdentity(
        val nativeFileId: Int,
        val remoteFileId: String,
        val remoteUniqueId: String,
    )

    /** Resolves all three file identifiers without treating unique_id as a remote.id substitute. */
    private suspend fun resolveGalleryIdentity(id: Int, item: MediaItemEntity): MediaItemEntity {
        val full = resolveFileIdentity(
            id,
            item.tdlibFileId,
            item.remoteFileId,
            item.remoteUniqueId,
        )
        val thumbnail = resolveFileIdentity(
            id,
            item.thumbnailFileId,
            item.thumbnailRemoteFileId,
            item.thumbnailRemoteUniqueId,
        )
        return item.copy(
            tdlibFileId = full.nativeFileId,
            remoteFileId = full.remoteFileId,
            remoteUniqueId = full.remoteUniqueId,
            thumbnailFileId = thumbnail.nativeFileId,
            thumbnailRemoteFileId = thumbnail.remoteFileId,
            thumbnailRemoteUniqueId = thumbnail.remoteUniqueId,
        )
    }

    /**
     * getFile can fill missing remote fields when TDLib supplied a native ID. getRemoteFile is
     * used only for a real remote.id; unique_id is never passed to that resolver. Every known
     * field must agree, while blank fields may be filled by the verified response.
     */
    private suspend fun resolveFileIdentity(
        id: Int,
        nativeFileId: Int,
        remoteFileId: String,
        remoteUniqueId: String,
    ): ResolvedFileIdentity {
        require(nativeFileId >= 0) { "TDLib returned a negative native file ID." }
        if (remoteFileId.isNotBlank()) require(isValidRemoteId(remoteFileId)) {
            "TDLib returned a malformed remote file ID."
        }
        if (remoteUniqueId.isNotBlank()) require(isValidRemoteUniqueId(remoteUniqueId)) {
            "TDLib returned a malformed remote unique ID."
        }
        if (nativeFileId > 0 && remoteFileId.isNotBlank() && remoteUniqueId.isNotBlank()) {
            return ResolvedFileIdentity(nativeFileId, remoteFileId, remoteUniqueId)
        }
        if (nativeFileId == 0 && !isDownloadableRemoteId(remoteFileId)) {
            // There is no supported resolver for a unique-id-only, URL-only, or unknown file.
            // In particular, do not call getRemoteFile for an HTTP(S) identity that needs
            // file-generation callbacks this app does not implement.
            return ResolvedFileIdentity(nativeFileId, remoteFileId, remoteUniqueId)
        }
        val file = if (nativeFileId > 0) {
            request(
                id,
                JSONObject()
                    .put("@type", "getFile")
                    .put("file_id", nativeFileId),
            )
        } else {
            request(
                id,
                JSONObject()
                    .put("@type", "getRemoteFile")
                    .put("remote_file_id", remoteFileId)
                    .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
            )
        }
        requireClientGeneration(id)
        val resolvedNativeFileId = file.optInt("id", 0)
        require(resolvedNativeFileId >= 0) { "TDLib returned a negative native file ID." }
        if (nativeFileId > 0) {
            require(resolvedNativeFileId == nativeFileId) {
                "TDLib resolved a different native file ID."
            }
        }
        val remote = file.optJSONObject("remote")
            ?: throw IllegalStateException("TDLib returned a file without remote metadata.")
        val actualRemoteFileId = remote.optString("id", "").orEmpty()
        val actualRemoteUniqueId = remote.optString("unique_id", "").orEmpty()
        if (actualRemoteFileId.isNotEmpty()) require(isValidRemoteId(actualRemoteFileId)) {
            "TDLib returned a malformed remote file ID."
        }
        if (actualRemoteUniqueId.isNotEmpty()) require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
            "TDLib returned a malformed remote unique ID."
        }
        if (remoteFileId.isNotBlank()) {
            require(isExpectedRemoteFile(actualRemoteFileId, remoteFileId)) {
                "TDLib resolved a different remote file ID."
            }
        }
        if (remoteUniqueId.isNotBlank()) {
            require(isExpectedRemoteUniqueFile(actualRemoteUniqueId, remoteUniqueId)) {
                "TDLib resolved a different remote unique ID."
            }
        }
        return ResolvedFileIdentity(
            nativeFileId = resolvedNativeFileId,
            remoteFileId = actualRemoteFileId,
            remoteUniqueId = actualRemoteUniqueId,
        )
    }

    /** Maps a sync response and resolves missing native/remote metadata before persistence. */
    private suspend fun mapGalleryMessageForSync(
        id: Int,
        message: JSONObject,
        chatId: Long,
    ): MediaItemEntity? {
        val mapped = TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId) ?: return null
        val resolved = resolveGalleryIdentity(id, mapped)
        requireClientGeneration(id)
        return resolved.takeIf(::hasCompleteGalleryIdentity)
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
            remoteUniqueId = uploaded.remoteUniqueId.ifEmpty { saved.remoteUniqueId },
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
        val generation = directDownloadGeneration.get()
        return directDownloadMutex.withLock {
            requireDirectDownloadGeneration(generation)
            downloadSavedMessagesArchiveResolved(archive)
        }
    }

    private suspend fun downloadSavedMessagesArchiveResolved(archive: SavedMessagesArchive): String {
        require(archive.chatId != 0L && isPersistentTdlibMessageId(archive.messageId))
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
        require(archive.remoteFileId.isEmpty() || saved.remoteFileId.isEmpty() ||
            archive.remoteFileId == saved.remoteFileId) { "The archive remote file ID changed." }
        require(archive.remoteUniqueId.isEmpty() || saved.remoteUniqueId.isEmpty() ||
            archive.remoteUniqueId == saved.remoteUniqueId) { "The archive remote unique ID changed." }
        val documentFile = message.optJSONObject("content")?.optJSONObject("document")
            ?.optJSONObject("document") ?: throw IllegalStateException("The archive document is missing.")
        val documentRemote = documentFile.optJSONObject("remote")
        val expectedRemoteFileId = archive.remoteFileId.takeIf { it.isNotEmpty() }
            ?: saved.remoteFileId.takeIf { it.isNotEmpty() }
            ?: documentRemote?.optString("id", "")?.takeIf { it.isNotEmpty() }
        val expectedRemoteUniqueId = archive.remoteUniqueId.takeIf { it.isNotEmpty() }
            ?: saved.remoteUniqueId.takeIf { it.isNotEmpty() }
            ?: documentRemote?.optString("unique_id", "")?.takeIf { it.isNotEmpty() }
        if (expectedRemoteFileId != null) require(isDownloadableRemoteId(expectedRemoteFileId)) {
            "The archive remote file ID must be a non-URL TDLib download identifier."
        }
        if (expectedRemoteUniqueId != null) require(isValidRemoteUniqueId(expectedRemoteUniqueId)) {
            "The archive remote unique ID is malformed."
        }
        require(expectedRemoteFileId != null) { "The archive has no downloadable remote.id." }
        val fileId = documentFile.optInt("id", 0)
        val resolvedFile = if (fileId > 0) {
            documentFile
        } else {
            request(
                id,
                JSONObject()
                    .put("@type", "getRemoteFile")
                    .put("remote_file_id", expectedRemoteFileId)
                    .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
            )
        }
        val resolvedRemote = resolvedFile.optJSONObject("remote")
        val actualRemoteFileId = resolvedRemote?.optString("id", "").orEmpty()
        val actualRemoteUniqueId = resolvedRemote?.optString("unique_id", "").orEmpty()
        require(isExpectedRemoteFile(actualRemoteFileId, expectedRemoteFileId)) {
            "TDLib resolved a different archive remote file ID."
        }
        require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
            "TDLib returned an archive without a remote unique ID."
        }
        if (expectedRemoteUniqueId != null) {
            require(isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedRemoteUniqueId)) {
                "TDLib resolved a different archive remote unique ID."
            }
        }
        val path = downloadFileById(
            id = id,
            fileId = resolvedFile.optInt("id", 0),
            updateGallery = false,
            expectedRemoteFileId = expectedRemoteFileId,
            expectedRemoteUniqueId = expectedRemoteUniqueId ?: actualRemoteUniqueId,
        ) ?: throw IllegalStateException("The Saved Messages archive could not be downloaded completely.")
        val file = File(path)
        requireClientGeneration(id)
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
        if (!isPersistentTdlibMessageId(messageId)) return null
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
            remoteUniqueId = file.optJSONObject("remote")?.optString("unique_id", "").orEmpty(),
            remoteFileId = file.optJSONObject("remote")?.optString("id", "").orEmpty(),
        )
    }

    private suspend fun downloadFileById(
        id: Int,
        fileId: Int,
        updateGallery: Boolean,
        expectedRemoteFileId: String? = null,
        expectedRemoteUniqueId: String? = null,
        expectedItemId: String? = null,
        priority: Int = 1,
        expectedRequestId: Long? = null,
    ): String? {
        if (fileId <= 0) return null
        if (expectedItemId?.let { cacheCleanupMediaIds.containsKey(it) } == true ||
            expectedRequestId != null && cancelRequestedDownloadRequests.containsKey(expectedRequestId)
        ) throw CancellationException("This download is being cache-cleaned or cancelled.")
        require(expectedRemoteFileId != null && isDownloadableRemoteId(expectedRemoteFileId)) {
            "Every download requires a non-URL TDLib remote.id."
        }
        require(expectedRemoteUniqueId != null && isValidRemoteUniqueId(expectedRemoteUniqueId)) {
            "Every download requires a valid remote unique ID."
        }
        require(!updateGallery || expectedItemId != null) {
            "A gallery download requires a stable row identity."
        }
        if (updateGallery) {
            require(
                isPersistentRemoteFileIdentity(
                    fileId,
                    expectedRemoteFileId.orEmpty(),
                    expectedRemoteUniqueId.orEmpty(),
                ),
            ) { "A gallery download requires a complete persistent remote identity." }
        }
        // Every direct download needs an ownership generation, including non-gallery archive
        // requests. Otherwise a reused native file ID can overlap a gallery request. Worker calls
        // supply their existing request ID and do not register a second owner here.
        val ownsRequest = expectedRequestId == null
        val requestId = expectedRequestId ?: if (ownsRequest) {
            downloadRequestIds.incrementAndGet()
        } else {
            null
        }
        if (ownsRequest) {
            val ownedRequestId = requestId ?: error("A download request ID is required.")
            synchronized(downloadStateLock) {
                if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
                    throw CancellationException("The TDLib client generation changed.")
                }
                check(activeDownloadRequests[fileId] == null) {
                    "The native file ID already has an active download request."
                }
                activeDownloadRequests[fileId] = ownedRequestId
                activeDownloadFileIds[ownedRequestId] = fileId
                expectedItemId?.let { activeDownloadMedia[ownedRequestId] = it }
                downloadRequested[fileId] = true
                downloadKinds[fileId] = DownloadKind.FULL
            }
        }
        try {
            val sendRequest: ((String) -> Unit)? = requestId?.let { ownedRequestId ->
                { payload: String ->
                    sendGuardedDownloadRequest(
                        id = id,
                        fileId = fileId,
                        expectedRequestId = ownedRequestId,
                        requireActiveRequest = true,
                        payload = payload,
                    )
                }
            }
            val file = request(
                id,
                JSONObject()
                    .put("@type", "downloadFile")
                    .put("file_id", fileId)
                    .put("priority", priority)
                    .put("offset", 0L)
                    .put("limit", 0L)
                    .put("synchronous", true),
                sendRequest = sendRequest,
            )
            if (file.optInt("id", 0) != fileId) {
                throw IllegalStateException("TDLib returned a different file than requested.")
            }
            val remote = file.optJSONObject("remote")
            val actualRemoteFileId = remote?.optString("id", "").orEmpty()
            val actualRemoteUniqueId = remote?.optString("unique_id", "").orEmpty()
            if (!isExpectedRemoteFile(actualRemoteFileId, expectedRemoteFileId)) {
                throw IllegalStateException("The downloaded file has a different remote.id.")
            }
            if (!isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedRemoteUniqueId)) {
                throw IllegalStateException("The downloaded file has a different remote unique ID.")
            }
            if (updateGallery) {
                require(
                    isPersistentRemoteFileIdentity(
                        fileId,
                        actualRemoteFileId,
                        actualRemoteUniqueId,
                    ),
                ) { "TDLib returned an incomplete downloaded file identity." }
                val applied = applyFile(
                    file = file,
                    expectedClientId = id,
                    expectedItemId = expectedItemId,
                    expectedRemoteFileId = expectedRemoteFileId,
                    expectedRemoteUniqueId = expectedRemoteUniqueId,
                    expectedRequestId = requestId,
                )
                if (!applied) {
                    throw IllegalStateException("The downloaded file could not be tied to the expected photo.")
                }
            }
            val local = file.optJSONObject("local") ?: return null
            val path = local.optString("path", "").orEmpty()
            return path.takeIf {
                local.optBoolean("is_downloading_completed", false) == true &&
                    File(it).isFile && File(it).length() > 0L
            }
        } finally {
            if (ownsRequest && requestId != null) clearDownloadRequest(fileId, requestId)
        }
    }

    private fun requireClient(): Int = clientId
        ?: throw IllegalStateException("TDLib is not ready.")

    private fun requireClientGeneration(id: Int) {
        if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
            throw CancellationException("The TDLib client generation changed.")
        }
    }

    override fun syncChannel() {
        if (closeRequested.get() || logoutInProgress.get()) return
        refreshAttemptedMediaIds.clear()
        syncScheduleJob?.cancel()
        syncScheduleJob = scope.launch {
            delay(750L)
            if (closeRequested.get() || logoutInProgress.get()) return@launch
            val request = OneTimeWorkRequestBuilder<ChannelSyncWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            // APPEND ensures a change received during a running pass gets a later clean pass. Room
            // cursors and the observed-message snapshot make either worker resumable after death.
            WorkManager.getInstance(context).enqueueUniqueWork(
                CHANNEL_SYNC_WORK,
                ExistingWorkPolicy.APPEND,
                request,
            )
        }
    }

    private fun cancelChannelSync() {
        syncScheduleJob?.cancel()
        syncScheduleJob = null
        try {
            WorkManager.getInstance(context).cancelUniqueWork(CHANNEL_SYNC_WORK)
        } catch (_: Exception) {
            // WorkManager may already be unavailable during process teardown.
        }
    }

    /** Runs one durable pass; the WorkManager worker and UI retry share the same mutex. */
    suspend fun reconcileChannel() {
        reconciliationMutex.withLock {
            if (closeRequested.get() || logoutInProgress.get()) {
                throw CancellationException("Channel synchronization is stopped.")
            }
            try {
                val id = requireClient()
                mutableSyncState.value = ChannelSyncState(
                    status = ChannelSyncStatus.RESOLVING_CHANNEL,
                    indexedCount = mediaDao.count(),
                    message = "Resolving the configured channel…",
                )
                val accessibleChatId = resolveConfiguredChannel(id)
                channelId = accessibleChatId
                mutableSyncState.value = ChannelSyncState(
                    status = ChannelSyncStatus.SYNCING,
                    chatId = accessibleChatId,
                    indexedCount = mediaDao.count(),
                    message = "Indexing channel photos and image documents…",
                )
                syncHistory(id, accessibleChatId)
                // Backfill migrated backup rows only after the channel rows have been verified.
                mediaDao.backfillBackupRemoteIds()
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
                throw error
            } catch (error: LinkageError) {
                mutableSyncState.value = mutableSyncState.value.copy(
                    status = ChannelSyncStatus.ERROR,
                    message = "TDLib native sync failed. Cached photos remain available.",
                )
                throw error
            }
        }
    }

    private suspend fun resolveConfiguredChannel(id: Int): Long {
        if (config.inviteLink.isBlank()) {
            throw IllegalStateException("Add telegram.invite_link to local.properties.")
        }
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
        return ensureChannelAccess(id, invite)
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
        val filters = listOf(PHOTO_FILTER, DOCUMENT_FILTER)
        val existing = mediaDao.reconciliationPass(chatId)
        val existingCursors = if (existing == null) {
            emptyList()
        } else {
            mediaDao.reconciliationCursors(chatId)
        }
        val cursorStateValid = try {
            if (existing == null || existing.status == "COMPLETE") {
                true
            } else {
                existing.status in setOf("RUNNING", "DIRTY", "ERROR") &&
                    existingCursors.size == filters.size &&
                    existingCursors.all { cursor ->
                        cursor.passId == existing.passId && cursor.filter in filters &&
                            (!cursor.complete || cursor.nextFromMessageId == 0L) &&
                            isValidTdlibMessageId(cursor.nextFromMessageId) &&
                            parseRequestedCursors(cursor.requestedCursors).all(::isValidTdlibMessageId)
                    } &&
                    existingCursors.map { it.filter }.toSet() == filters.toSet()
            }
        } catch (_: IllegalArgumentException) {
            false
        }
        val hasAmbiguousCursor = try {
            existing != null && existing.status != "COMPLETE" &&
                existingCursors.any {
                    isReconciliationCursorAmbiguous(
                        nextFromMessageId = it.nextFromMessageId,
                        complete = it.complete,
                        requestedCursors = parseRequestedCursors(it.requestedCursors),
                    )
                }
        } catch (_: IllegalArgumentException) {
            // Corrupt durable cursor data must not prevent recovery; start a fresh snapshot.
            true
        }
        val startFresh = existing == null || existing.status == "COMPLETE" ||
            existing.status == "DIRTY" || !cursorStateValid || hasAmbiguousCursor
        val pass = if (startFresh) {
            // A fresh observation snapshot never deletes rows by itself. It replaces only the
            // durable pass/cursor state; finalization remains the sole deletion authority.
            mediaDao.startReconciliation(chatId, UUID.randomUUID().toString(), filters)
            mediaDao.reconciliationPass(chatId) ?: error("Reconciliation pass could not be started.")
        } else {
            // Resume only a valid, unambiguous committed cursor. An interrupted request starts
            // fresh above so a response received just before process death cannot be skipped.
            val previous = requireNotNull(existing)
            mediaDao.resumeReconciliation(
                chatId = chatId,
                passId = previous.passId,
                expectedStatus = previous.status,
                expectedUpdatedAt = previous.updatedAt,
            )
        }

        try {
            for (filter in filters) {
                var cursor = mediaDao.reconciliationCursors(chatId).first { it.filter == filter }
                val requestedCursors = parseRequestedCursors(cursor.requestedCursors)
                    .map(::nextTdlibServerMessageId).toMutableSet()
                while (!cursor.complete) {
                    val fromMessageId = cursor.nextFromMessageId
                    val requestCursor = nextTdlibServerMessageId(fromMessageId)
                    if (requestCursor in requestedCursors) {
                        throw IllegalStateException("TDLib history cursor did not advance.")
                    }
                    cursor = fetchReconciliationPage(
                        id = id,
                        chatId = chatId,
                        filter = filter,
                        fromMessageId = fromMessageId,
                        passId = pass.passId,
                        requestedCursors = requestedCursors.toSet(),
                    )
                    requestedCursors.clear()
                    requestedCursors.addAll(
                        parseRequestedCursors(cursor.requestedCursors).map(::nextTdlibServerMessageId),
                    )
                }
            }
            val confirmedRemovalMessageIds = verifyReconciliationRemovals(id, chatId, pass.passId)
            requireClientGeneration(id)
            mediaDao.finalizeReconciliation(
                chatId = chatId,
                passId = pass.passId,
                filters = filters,
                confirmedRemovalMessageIds = confirmedRemovalMessageIds,
                expectedPassUpdatedAt = pass.updatedAt,
            )
        } catch (error: CancellationException) {
            // Leave RUNNING state and the last committed page for the next worker.
            throw error
        } catch (error: Exception) {
            val current = mediaDao.reconciliationPass(chatId)
            if (current?.passId == pass.passId && current.status == "RUNNING") {
                mediaDao.replaceReconciliationPass(
                    current.copy(
                        status = "ERROR",
                        error = error.userMessage(),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            throw error
        }
    }

    /**
     * TDLib can advance past raw messages which it later filters out of the JSON array. Verify
     * every remaining local candidate directly instead of treating an omitted ID as proof of
     * deletion. A late media observation protects the row; only confirmed missing/non-media IDs
     * are authorized for cleanup.
     */
    private suspend fun verifyReconciliationRemovals(
        id: Int,
        chatId: Long,
        passId: String,
    ): List<Long> {
        val candidates = mediaDao.reconciliationDeletionCandidates(chatId, passId)
        val confirmedRemovalMessageIds = mutableListOf<Long>()
        for (candidate in candidates) {
            if (!isPersistentTdlibMessageId(candidate.messageId)) {
                // Temporary/local IDs are not valid observation keys or proof that a persistent
                // channel row is gone. Leave the row unconfirmed so it cannot be deleted.
                continue
            }
            val message = try {
                request(
                    id,
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", candidate.messageId),
                )
            } catch (error: TdlibRequestException) {
                if (error.code != 404) throw error
                mediaDao.recordReconciliationObservation(
                    chatId = chatId,
                    passId = passId,
                    messageId = candidate.messageId,
                    item = null,
                    isMedia = false,
                )
                confirmedRemovalMessageIds += candidate.messageId
                continue
            }
            requireClientGeneration(id)
            if (message.optLong("chat_id", 0L) != chatId ||
                message.optLong("id", 0L) != candidate.messageId
            ) {
                throw IllegalStateException("TDLib returned a different channel message during cleanup.")
            }
            val item = mapGalleryMessageForSync(id, message, chatId)
            val galleryMessage = isGalleryMessage(message)
            val knownNonGallery = isKnownNonGalleryMessage(message)
            mediaDao.recordReconciliationObservation(
                chatId = chatId,
                passId = passId,
                messageId = candidate.messageId,
                item = item,
                // Unknown, malformed, and gallery payloads are not deletion proof. Protect the
                // row and let a later complete pass refresh or explicitly remove it.
                isMedia = item != null || galleryMessage || !knownNonGallery,
            )
            if (item == null && !galleryMessage && knownNonGallery) {
                confirmedRemovalMessageIds += candidate.messageId
            }
        }
        return confirmedRemovalMessageIds
    }

    private suspend fun fetchReconciliationPage(
        id: Int,
        chatId: Long,
        filter: String,
        fromMessageId: Long,
        passId: String,
        requestedCursors: Set<Long>,
    ): ChannelReconciliationCursorEntity {
        val previousCursor = mediaDao.reconciliationCursors(chatId).first { it.filter == filter }
        require(
            previousCursor.passId == passId && !previousCursor.complete &&
                previousCursor.nextFromMessageId == fromMessageId,
        )
        val requestCursor = nextTdlibServerMessageId(fromMessageId)
        val attemptedCursors = requestedCursors + requestCursor
        // Commit the attempt before network I/O. If this page is interrupted, the next pass must
        // start a fresh observation snapshot rather than assume the uncommitted page was seen.
        mediaDao.recordReconciliationRequest(
            chatId = chatId,
            passId = passId,
            filter = filter,
            expectedNextFromMessageId = previousCursor.nextFromMessageId,
            expectedRequestedCursors = previousCursor.requestedCursors,
            requestedCursors = encodeRequestedCursors(attemptedCursors),
        )
        val response = request(
            id,
            historyRequest(chatId, requestCursor, PAGE_SIZE, filter),
        )
        requireClientGeneration(id)
        val messageArray = response.optJSONArray("messages")
            ?: throw IllegalStateException("TDLib history response is missing messages.")
        val nextCursorValue = response.opt("next_from_message_id")
        if (nextCursorValue !is Number) {
            throw IllegalStateException("TDLib history response has an invalid next cursor.")
        }
        val nextFromMessageId = response.optLong("next_from_message_id", 0L)
        val messages = messageArray.messages()
        if (messages.size != messageArray.length()) {
            throw IllegalStateException("TDLib history response contains an invalid message.")
        }
        val items = mutableListOf<MediaItemEntity>()
        val seenMessages = mutableListOf<ChannelReconciledMessageEntity>()
        val messageIds = mutableSetOf<Long>()
        messages.forEach { message ->
            val messageChatId = message.optLong("chat_id", 0L)
            val messageId = message.optLong("id", 0L)
            if (messageChatId != chatId || !isPersistentTdlibMessageId(messageId) ||
                message.optJSONObject("content") == null
            ) {
                throw IllegalStateException("TDLib returned an invalid persistent channel message.")
            }
            if (!messageIds.add(messageId)) {
                throw IllegalStateException("TDLib returned a duplicate message in one history page.")
            }
            val galleryMessage = isGalleryMessage(message)
            val knownNonGallery = isKnownNonGalleryMessage(message)
            val item = mapGalleryMessageForSync(id, message, chatId)
            if (item == null && (galleryMessage || !knownNonGallery)) {
                // Incomplete, unknown, and malformed gallery evidence is not deletion proof.
                // Record media evidence and retain any existing row for a later verified refresh.
                seenMessages += ChannelReconciledMessageEntity(
                    passId = passId,
                    chatId = chatId,
                    messageId = messageId,
                    isMedia = true,
                )
                return@forEach
            }
            item?.let { items += it }
            seenMessages += ChannelReconciledMessageEntity(
                passId = passId,
                chatId = chatId,
                messageId = messageId,
                isMedia = item != null,
            )
        }
        val position = resolveReconciliationCursor(
            nextFromMessageId = nextFromMessageId,
            requestedCursors = attemptedCursors,
        )
        val updatedCursor = previousCursor.copy(
            nextFromMessageId = position.nextFromMessageId,
            complete = position.complete,
            requestedCursors = encodeRequestedCursors(attemptedCursors),
            updatedAt = System.currentTimeMillis(),
        )
        requireClientGeneration(id)
        mediaDao.saveReconciliationPage(
            chatId = chatId,
            passId = passId,
            filter = filter,
            requestedFromMessageId = fromMessageId,
            items = items,
            seenMessages = seenMessages,
            nextCursor = position.nextFromMessageId,
            complete = position.complete,
            requestedCursors = updatedCursor.requestedCursors,
        )
        items.forEach { item ->
            failedDownloads.remove(item.tdlibFileId)
            failedDownloads.remove(item.thumbnailFileId)
        }
        seenMessages.filter { it.isMedia }.forEach { seen ->
            // A protected/incomplete item may become refreshable on the next visible snapshot.
            refreshAttemptedMediaIds.remove("$chatId:${seen.messageId}")
        }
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
        return updatedCursor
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

    private fun onNewMessage(message: JSONObject, expectedClientId: Int) {
        if (clientId != expectedClientId) return
        scope.launch {
            if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return@launch
            try {
                indexMessage(message, expectedClientId)
            } catch (error: Exception) {
                // A malformed live update must not stop the receive loop or background sync.
            }
        }
    }

    private fun onMessageChanged(chatId: Long, messageId: Long, expectedClientId: Int) {
        if (chatId == 0L || messageId == 0L || chatId != channelId ||
            clientId != expectedClientId
        ) return
        scope.launch {
            if (clientId != expectedClientId) return@launch
            try {
                val message = request(
                    expectedClientId,
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", messageId),
                )
                if (clientId != expectedClientId) return@launch
                if (message.optLong("chat_id", 0L) != chatId ||
                    message.optLong("id", 0L) != messageId
                ) {
                    throw IllegalStateException("TDLib returned a different channel message.")
                }
                indexMessage(message, expectedClientId)
            } catch (error: TdlibRequestException) {
                // A missing remote message is reconciled only after a complete clean pass.
                if (error.code == 404 && clientId == expectedClientId) {
                    try {
                        mediaDao.markReconciliationDirty(chatId, System.currentTimeMillis())
                    } catch (_: Exception) {
                        return@launch
                    }
                    if (clientId == expectedClientId) syncChannel()
                }
            } catch (error: Exception) {
                // The next sync/page or a subsequent update can retry this refresh.
            }
        }
    }

    private fun onMessagesDeleted(update: JSONObject, expectedClientId: Int) {
        val chatId = update.optLong("chat_id", 0L)
        if (chatId == 0L || chatId != channelId || clientId != expectedClientId) return
        val ids = update.optJSONArray("message_ids")?.let { array ->
            buildList<Long> {
                for (index in 0 until array.length()) {
                    val messageId = array.optLong(index, 0L)
                    if (messageId != 0L) add(messageId)
                }
            }
        }.orEmpty()
        if (ids.isEmpty()) return
        // Do not delete local rows in the receive loop. Invalidate an active snapshot before
        // scheduling the clean pass that owns removal and protects local-only edited copies.
        scope.launch {
            if (clientId != expectedClientId) return@launch
            try {
                mediaDao.markReconciliationDirty(chatId, System.currentTimeMillis())
            } catch (_: Exception) {
                return@launch
            }
            if (clientId == expectedClientId) syncChannel()
        }
    }

    private suspend fun indexMessage(message: JSONObject, expectedClientId: Int) {
        if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return
        val chatId = channelId ?: return
        if (message.optLong("chat_id", 0L) != chatId) return
        val messageId = message.optLong("id", 0L)
        if (!isPersistentTdlibMessageId(messageId)) return
        val item = mapGalleryMessageForSync(expectedClientId, message, chatId)
        if (item == null) {
            // Invalidate any active snapshot before scheduling a fresh full pass. Invalid
            // gallery payloads are protected by that pass rather than written over cached rows.
            if (clientId != expectedClientId) return
            mediaDao.saveLiveMessage(chatId, messageId, null)
            if (clientId == expectedClientId) syncChannel()
            return
        }
        if (clientId != expectedClientId) return
        val invalidatedPass = mediaDao.saveLiveMessage(chatId, messageId, item)
        if (clientId != expectedClientId) return
        if (invalidatedPass) syncChannel()
        phase5WorkScheduler.scheduleSmartIndex()
        faceIndexingController.schedule()
    }

    override fun setVisibleItems(items: List<VisibleMediaDownload>) {
        if (closeRequested.get() || logoutInProgress.get()) return
        val nextItems = withoutAmbiguousFileIds(
            items.filterNot {
                it.mediaId.startsWith("local:") || it.mediaId.startsWith("portable:")
            },
        ).associateBy { it.mediaId }
        synchronized(downloadStateLock) {
        val previousIds = visibleFileIds.keys.toSet()
        val nextIds = visibleDownloadFileIds(nextItems.values.toList())

        visibleMediaIds.clear()
        visibleItems.clear()
        nextItems.keys.forEach { visibleMediaIds[it] = true }
        nextItems.values.forEach { visibleItems[it.mediaId] = it }
        visibleFileIds.clear()
        nextIds.forEach { visibleFileIds[it] = true }

        offscreenFileIds(previousIds, nextItems.values.toList()).forEach { fileId ->
            // The file ID, not merely the media row, defines the download window. If a refresh
            // changed the ID, cancel the stale request and let the new snapshot queue its ID.
            val requestId = activeDownloadRequests[fileId]
            if (requestId != null) {
                cancelDownloadAndForget(fileId, requestId)
            } else {
                downloadRequested.remove(fileId)
                downloadKinds.remove(fileId)
                failedDownloads.remove(fileId)
                cancelDownload(fileId, null)
            }
        }
        // A refreshed numeric ID can differ from the ID in the last Room snapshot. Cancel the
        // current request as well when its media item has left the visible window.
        activeDownloadMedia.entries.filter { it.value !in nextItems.keys }.forEach { entry ->
            val requestId = entry.key
            val fileId = activeDownloadFileIds[requestId]
            if (fileId != null && activeDownloadRequests[fileId] == requestId) {
                cancelDownloadAndForget(fileId, requestId)
            } else if (fileId != null) {
                clearDownloadRequest(fileId, requestId)
            }
        }
        nextItems.values.forEachIndexed { index, item ->
            val fullReady = item.fullPath?.let { File(it).isFile } == true
            val thumbnailReady = item.thumbnailPath?.let { File(it).isFile } == true ||
                fullReady && item.fullFileId == item.thumbnailFileId
            val thumbnailPriority = thumbnailDownloadPriority(index)
            val fullPriority = fullDownloadPriority(index)
            if ((!fullReady && item.fullFileId <= 0) ||
                (!thumbnailReady && item.thumbnailFileId <= 0)
            ) {
                refreshVisibleItem(item)
            }
            if (!thumbnailReady && item.thumbnailFileId > 0) {
                enqueueDownload(item.thumbnailFileId, DownloadKind.THUMBNAIL, thumbnailPriority, item)
            }
            if (!fullReady && item.fullFileId > 0 && item.fullFileId != item.thumbnailFileId) {
                enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority, item)
            } else if (!fullReady && item.fullFileId > 0) {
                // A photo with only one size uses the same file for both stages.
                enqueueDownload(item.fullFileId, DownloadKind.FULL, fullPriority, item)
            }
        }
        }
    }

    /** Resolves missing process-local IDs without issuing a download from a stale/empty ID. */
    private fun refreshVisibleItem(item: VisibleMediaDownload) {
        if (cacheCleanupMediaIds.containsKey(item.mediaId)) {
            refreshAttemptedMediaIds.remove(item.mediaId)
            return
        }
        if (item.mediaId.startsWith("local:") || item.mediaId.startsWith("portable:") ||
            item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId) ||
            refreshAttemptedMediaIds.containsKey(item.mediaId)
        ) return
        if (refreshingMediaIds.putIfAbsent(item.mediaId, true) != null) return
        if (refreshAttemptedMediaIds.putIfAbsent(item.mediaId, true) != null) {
            refreshingMediaIds.remove(item.mediaId)
            return
        }
        val generation = directDownloadGeneration.get()
        scope.launch {
            try {
                val id = clientId
                if (id == null) {
                    // A pre-authorization visible snapshot must be retryable after ready.
                    refreshAttemptedMediaIds.remove(item.mediaId)
                    return@launch
                }
                // Visible refreshes are direct Room-writing operations too. Serialize them with
                // cache cleanup so an in-flight getMessage cannot restore a deleted cache path.
                directDownloadMutex.withLock {
                    if (cacheCleanupMediaIds.containsKey(item.mediaId)) {
                        refreshAttemptedMediaIds.remove(item.mediaId)
                        return@withLock
                    }
                    requireDirectDownloadGeneration(generation)
                    val fullReady = item.fullPath?.let { File(it).isFile } == true
                    val thumbnailReady = item.thumbnailPath?.let { File(it).isFile } == true ||
                        fullReady && item.fullFileId == item.thumbnailFileId
                    refreshMessageForDownload(
                        id = id,
                        chatId = item.chatId,
                        messageId = item.messageId,
                        expectedRemoteFileId = item.fullRemoteFileId.takeIf {
                            !fullReady && it.isNotEmpty()
                        },
                        expectedRemoteUniqueId = item.fullRemoteUniqueId.takeIf {
                            !fullReady && it.isNotEmpty()
                        },
                        expectedThumbnailRemoteFileId = item.thumbnailRemoteFileId.takeIf {
                            !thumbnailReady && it.isNotEmpty()
                        },
                        expectedThumbnailRemoteUniqueId = item.thumbnailRemoteUniqueId.takeIf {
                            !thumbnailReady && it.isNotEmpty()
                        },
                    )
                }
            } catch (_: CancellationException) {
                // A later reconciliation or visible-window refresh can retry.
            } catch (_: Exception) {
                // Keep the cached row; a later reconciliation can retry without deleting it.
            } catch (_: LinkageError) {
                // Native failure likewise leaves the durable row untouched.
            } finally {
                if (directDownloadGeneration.get() != generation) {
                    refreshAttemptedMediaIds.remove(item.mediaId)
                }
                refreshingMediaIds.remove(item.mediaId)
            }
        }
    }

    private fun enqueueDownload(
        fileId: Int,
        kind: DownloadKind,
        priority: Int,
        item: VisibleMediaDownload,
    ) {
        if (closeRequested.get() || logoutInProgress.get() || fileId <= 0) return
        if (item.chatId == 0L || !isPersistentTdlibMessageId(item.messageId)) return
        val requestId = downloadRequestIds.incrementAndGet()
        synchronized(downloadStateLock) {
            if (closeRequested.get() || logoutInProgress.get() ||
                cacheCleanupMediaIds.containsKey(item.mediaId) ||
                !visibleFileIds.containsKey(fileId) || failedDownloads.containsKey(fileId)
            ) return
            // Do not overwrite the kind or ownership of an existing request for this native ID.
            if (activeDownloadRequests.containsKey(fileId)) return
            if (downloadRequested[fileId] == true) {
                // A queued marker without an active owner is stale; the new request ID will make
                // any old queue entry fail its generation check.
                downloadRequested.remove(fileId, true)
                downloadKinds.remove(fileId)
            }
            if (downloadRequested.putIfAbsent(fileId, true) != null) return
            downloadKinds[fileId] = kind
            activeDownloadRequests[fileId] = requestId
            activeDownloadMedia[requestId] = item.mediaId
            activeDownloadFileIds[requestId] = fileId
            if (downloadQueue.trySend(DownloadRequest(fileId, kind, priority, requestId, item)).isFailure) {
                activeDownloadRequests.remove(fileId, requestId)
                activeDownloadMedia.remove(requestId)
                activeDownloadFileIds.remove(requestId)
                downloadRequested.remove(fileId, true)
                downloadKinds.remove(fileId)
            }
        }
    }

    private fun clearDownloadRequest(fileId: Int, requestId: Long) {
        synchronized(downloadStateLock) {
            val currentFileId = activeDownloadFileIds[requestId] ?: fileId
            val currentOwner = activeDownloadRequests[currentFileId]
            val replacedByNewOwner = currentOwner != null && currentOwner != requestId
            // Native cancellation is still in flight while this request owns the ID. A different
            // owner proves that the old handle is stale and may be abandoned without touching the
            // replacement's state; an unowned handle remains fail-closed during cancellation.
            if (cancellingDownloadRequests.containsKey(requestId) && !replacedByNewOwner) return
            // A file ID can be reused by a newer request. Preserve a different owner's state,
            // but also clean stale queued state when this request's active entry is already gone.
            val originalOwner = activeDownloadRequests[fileId]
            if (currentOwner == requestId) activeDownloadRequests.remove(currentFileId, requestId)
            if (fileId != currentFileId && originalOwner == requestId) {
                activeDownloadRequests.remove(fileId, requestId)
            }
            activeDownloadMedia.remove(requestId)
            activeDownloadFileIds.remove(requestId)

            fun clearFileState(id: Int, owner: Long?) {
                if (owner == null || owner == requestId) {
                    downloadRequested.remove(id, true)
                    downloadKinds.remove(id)
                }
            }
            clearFileState(currentFileId, currentOwner)
            if (fileId != currentFileId) clearFileState(fileId, originalOwner)
            if (replacedByNewOwner) {
                cancellingDownloadRequests.remove(requestId, true)
                cancelRequestedDownloadRequests.remove(requestId, true)
            }
        }
    }

    /** Finishes ownership cleanup only after native cancellation or a confirmed completed request. */
    private fun finishDownloadCancellation(fileId: Int, requestId: Long): Boolean {
        synchronized(downloadStateLock) {
            val trackedFileId = activeDownloadFileIds[requestId] ?: fileId
            val trackedOwner = activeDownloadRequests[trackedFileId]
            val originalOwner = activeDownloadRequests[fileId]
            if (trackedOwner != null && trackedOwner != requestId ||
                fileId != trackedFileId && originalOwner != null && originalOwner != requestId
            ) return false
            // Keep cancelRequested set until ownership is gone, so a worker cannot send a
            // replacement download in the small interval between these two cleanup steps.
            cancellingDownloadRequests.remove(requestId, true)
            clearDownloadRequest(trackedFileId, requestId)
            if (fileId != trackedFileId) clearDownloadRequest(fileId, requestId)
            downloadRequested.remove(trackedFileId, true)
            downloadKinds.remove(trackedFileId)
            failedDownloads.remove(trackedFileId, true)
            cancelRequestedDownloadRequests.remove(requestId, true)
            return true
        }
    }

    /** Keeps the request handle alive until native cancellation has completed. */
    private fun cancelDownloadAndForget(fileId: Int, requestId: Long) {
        val id = clientId ?: return
        val cancellation = CompletableDeferred<Unit>()
        var registered = false
        synchronized(downloadStateLock) {
            cancelRequestedDownloadRequests[requestId] = true
            if (!downloadCancellations.containsKey(requestId)) {
                // A marker without a deferred belongs to a failed earlier attempt. Keep it so the
                // worker stays paused, but allow this attempt to replace the completed waiter.
                cancellingDownloadRequests[requestId] = true
                downloadCancellations[requestId] = cancellation
                registered = true
            }
        }
        if (!registered) return
        scope.launch {
            val cancelledFileId = activeDownloadFileIds[requestId] ?: fileId
            var confirmed = false
            try {
                cancelDownloadAndWait(id, cancelledFileId, requestId)
                confirmed = true
            } catch (_: CancellationException) {
                // If a replacement owns the native ID, abandon only the stale old handle. If the
                // old request still owns it (or is unowned), clearDownloadRequest stays fail-closed.
                clearDownloadRequest(cancelledFileId, requestId)
            } catch (_: Exception) {
                // Keep the marker: cache cleanup must retry or fail rather than delete under work.
            } catch (_: LinkageError) {
                // Native failure likewise leaves the ownership handle in place.
            }
            try {
                if (confirmed && clientId == id && !closeRequested.get() && !logoutInProgress.get()) {
                    val finished = finishDownloadCancellation(cancelledFileId, requestId)
                    if (finished) {
                        // Reapply before waking cleanup waiters. If this creates a replacement
                        // request, cancelDownloadForItem observes it in the next quiescence round.
                        val snapshot = visibleItems.values.toList()
                        if (snapshot.isNotEmpty()) setVisibleItems(snapshot)
                    }
                }
            } finally {
                downloadCancellations.remove(requestId, cancellation)
                cancellation.complete(Unit)
            }
        }
    }

    /** Sends only while the expected request generation still owns this native file ID. */
    private fun sendGuardedDownloadRequest(
        id: Int,
        fileId: Int,
        expectedRequestId: Long?,
        requireActiveRequest: Boolean,
        payload: String,
        allowCancellation: Boolean = false,
    ) {
        synchronized(downloadStateLock) {
            if (!allowCancellation && expectedRequestId != null &&
                cancelRequestedDownloadRequests.containsKey(expectedRequestId)
            ) {
                throw CancellationException("Download cancellation was requested.")
            }
            val currentRequestId = activeDownloadRequests[fileId]
            val allowed = when {
                requireActiveRequest -> currentRequestId == expectedRequestId
                expectedRequestId != null -> currentRequestId == null || currentRequestId == expectedRequestId
                else -> currentRequestId == null
            }
            if (!allowed) throw CancellationException("The download request generation changed.")
            JsonClient.send(id, payload)
        }
    }

    /** Waits for native cancellation before a caller removes the corresponding cache file. */
    private suspend fun cancelDownloadAndWait(
        id: Int,
        fileId: Int,
        expectedRequestId: Long,
    ) {
        if (clientId != id || closeRequested.get() || logoutInProgress.get()) {
            throw CancellationException("The TDLib client generation changed during cancellation.")
        }
        try {
            request(
                id,
                JSONObject()
                    .put("@type", "cancelDownloadFile")
                    .put("file_id", fileId)
                    .put("only_if_pending", false),
                allowFloodWait = false,
                sendRequest = { payload ->
                    sendGuardedDownloadRequest(
                        id = id,
                        fileId = fileId,
                        expectedRequestId = expectedRequestId,
                        requireActiveRequest = true,
                        payload = payload,
                        allowCancellation = true,
                    )
                },
            )
        } catch (error: TdlibRequestException) {
            // An already-completed or unknown native download cannot be cancelled; its request
            // ownership is still cleared by the caller, but other errors abort cache cleanup.
            if (error.code != 404) throw error
        }
    }

    private fun cancelDownload(fileId: Int, expectedRequestId: Long? = null) {
        val id = clientId ?: return
        // v1.8.72: false also stops requests already sent to the server; true would only
        // cancel work that has not started yet. The send guard prevents an old cancellation
        // from stopping a newer request which reused the same numeric ID.
        sendFireAndForget(
            id,
            JSONObject()
                .put("@type", "cancelDownloadFile")
                .put("file_id", fileId)
                .put("only_if_pending", false),
            reportErrors = false,
            allowFloodWait = false,
                sendRequest = { payload ->
                    sendGuardedDownloadRequest(
                        id = id,
                        fileId = fileId,
                        expectedRequestId = expectedRequestId,
                        requireActiveRequest = false,
                        payload = payload,
                        allowCancellation = true,
                    )
                },
        )
    }

    private fun resetDownloadWorkers(preserveVisible: Boolean = false) {
        downloadWorkersJob?.cancel()
        downloadWorkersJob = null
        downloadWorkersStarted.set(false)
        val cancellationWaiters = downloadCancellations.values.toList()
        synchronized(downloadStateLock) {
            cancellingDownloadRequests.clear()
            cancelRequestedDownloadRequests.clear()
            downloadCancellations.clear()
            activeDownloadRequests.clear()
            activeDownloadMedia.clear()
            activeDownloadFileIds.clear()
            downloadRequested.clear()
            downloadKinds.clear()
            failedDownloads.clear()
            if (!preserveVisible) {
                visibleFileIds.clear()
                visibleMediaIds.clear()
                visibleItems.clear()
            }
            refreshingMediaIds.clear()
            refreshAttemptedMediaIds.clear()
            while (downloadQueue.tryReceive().isSuccess) {
                // Discard work belonging to the closed TDLib session.
            }
        }
        cancellationWaiters.forEach { it.complete(Unit) }
    }

    private fun ensureDownloadWorkers() {
        // Called only after authorizationStateReady; visible items may queue earlier safely.
        if (!downloadWorkersStarted.compareAndSet(false, true)) return
        downloadWorkersJob = scope.launch {
            repeat(3) {
                launch {
                    for (download in downloadQueue) {
                        val requestId = download.requestId
                        if (cancellingDownloadRequests.containsKey(requestId)) continue
                        // A stale queue entry must not clear or fail a newer request for the same file.
                        if (activeDownloadRequests[download.fileId] != requestId) {
                            clearDownloadRequest(download.fileId, requestId)
                            continue
                        }
                        val id = clientId
                        if (id == null || !visibleMediaIds.containsKey(download.media.mediaId) ||
                            downloadRequested[download.fileId] != true
                        ) {
                            clearDownloadRequest(download.fileId, requestId)
                            continue
                        }
                        var attemptedFileId = download.fileId
                        var attemptedItemId: String? = null
                        var attemptedRemoteId: String? = null
                        var attemptedRemoteUniqueId: String? = null
                        try {
                            if (cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                                // Keep the ownership handle until cleanup cancels it; clearing it
                                // here could authorize deletion while native work is still active.
                                throw CancellationException("This media row is being cache-cleaned.")
                            }
                            // getMessage is mandatory before every channel download. It refreshes
                            // both variants and clears a stored FAILED state for the new identity.
                            val expectedFullRemoteFileId = download.media.fullRemoteFileId.takeIf {
                                it.isNotEmpty()
                            }
                            val expectedFullRemoteUniqueId = download.media.fullRemoteUniqueId.takeIf {
                                it.isNotEmpty()
                            }
                            val expectedThumbnailRemoteFileId =
                                download.media.thumbnailRemoteFileId.takeIf { it.isNotEmpty() }
                            val expectedThumbnailRemoteUniqueId =
                                download.media.thumbnailRemoteUniqueId.takeIf { it.isNotEmpty() }
                            val refreshed = refreshMessageForDownload(
                                id = id,
                                chatId = download.media.chatId,
                                messageId = download.media.messageId,
                                expectedRemoteFileId = if (download.kind == DownloadKind.FULL) {
                                    expectedFullRemoteFileId
                                } else {
                                    null
                                },
                                expectedRemoteUniqueId = if (download.kind == DownloadKind.FULL) {
                                    expectedFullRemoteUniqueId
                                } else {
                                    null
                                },
                                expectedThumbnailRemoteFileId = if (
                                    download.kind == DownloadKind.THUMBNAIL
                                ) {
                                    expectedThumbnailRemoteFileId
                                } else {
                                    null
                                },
                                expectedThumbnailRemoteUniqueId = if (
                                    download.kind == DownloadKind.THUMBNAIL
                                ) {
                                    expectedThumbnailRemoteUniqueId
                                } else {
                                    null
                                },
                            )
                            if (cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                                throw CancellationException("This media row is being cache-cleaned.")
                            }
                            failedDownloads.remove(download.media.fullFileId)
                            failedDownloads.remove(download.media.thumbnailFileId)
                            val identities = when (download.kind) {
                                DownloadKind.FULL -> Triple(
                                    refreshed.tdlibFileId,
                                    refreshed.remoteFileId,
                                    refreshed.remoteUniqueId,
                                )
                                DownloadKind.THUMBNAIL -> Triple(
                                    refreshed.thumbnailFileId,
                                    refreshed.thumbnailRemoteFileId,
                                    refreshed.thumbnailRemoteUniqueId,
                                )
                            }
                            val fileId = identities.first
                            val remoteFileId = identities.second
                            val remoteUniqueId = identities.third
                            require(
                                isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId) &&
                                    isDownloadableRemoteId(remoteFileId),
                            ) { "TDLib did not provide a downloadable persistent file identity." }
                            if (!visibleMediaIds.containsKey(download.media.mediaId) ||
                                activeDownloadRequests[download.fileId] != requestId
                            ) {
                                clearDownloadRequest(download.fileId, requestId)
                                continue
                            }
                            attemptedFileId = fileId
                            attemptedItemId = refreshed.id
                            attemptedRemoteId = remoteFileId
                            attemptedRemoteUniqueId = remoteUniqueId
                            if (fileId != download.fileId) {
                                val updatedMedia = download.media.copy(
                                    fullFileId = refreshed.tdlibFileId,
                                    thumbnailFileId = refreshed.thumbnailFileId,
                                    fullPath = refreshed.localPath,
                                    thumbnailPath = refreshed.thumbnailPath,
                                    fullRemoteUniqueId = refreshed.remoteUniqueId,
                                    thumbnailRemoteUniqueId = refreshed.thumbnailRemoteUniqueId,
                                    fullRemoteFileId = refreshed.remoteFileId,
                                    thumbnailRemoteFileId = refreshed.thumbnailRemoteFileId,
                                )
                                val requeue = synchronized(downloadStateLock) {
                                    val existingRequest = activeDownloadRequests[fileId]
                                    if (existingRequest == null) {
                                        // Native IDs are process-local. Do not leave the old
                                        // request registered under a stale ID.
                                        clearDownloadRequest(download.fileId, requestId)
                                        // No active owner exists, so any queued marker for the
                                        // refreshed ID is stale and must not suppress requeueing.
                                        downloadRequested.remove(fileId, true)
                                        downloadKinds.remove(fileId)
                                        failedDownloads.remove(fileId, true)
                                        visibleFileIds[fileId] = true
                                        true
                                    } else {
                                        false
                                    }
                                }
                                if (!requeue) {
                                    throw IllegalStateException(
                                        "The refreshed numeric file ID is already in use.",
                                    )
                                }
                                // Let the next visible snapshot reconcile the complete window.
                                enqueueDownload(fileId, download.kind, download.priority, updatedMedia)
                                continue
                            }
                            val requestStillCurrent = synchronized(downloadStateLock) {
                                if (activeDownloadRequests[download.fileId] == requestId) {
                                    activeDownloadFileIds[requestId] = fileId
                                    true
                                } else {
                                    false
                                }
                            }
                            if (!requestStillCurrent) {
                                clearDownloadRequest(download.fileId, requestId)
                                continue
                            }
                            val downloaded = downloadFileById(
                                id = id,
                                fileId = fileId,
                                updateGallery = true,
                                expectedRemoteFileId = remoteFileId,
                                expectedRemoteUniqueId = remoteUniqueId,
                                expectedItemId = refreshed.id,
                                priority = download.priority,
                                expectedRequestId = requestId,
                            )
                            if (downloaded == null) {
                                throw IllegalStateException("TDLib did not complete the requested download.")
                            }
                            clearDownloadRequest(download.fileId, requestId)
                        } catch (error: CancellationException) {
                            if (!cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                                clearDownloadRequest(download.fileId, requestId)
                            }
                            if (!currentCoroutineContext().isActive) return@launch
                        } catch (error: Exception) {
                            val markFailure = synchronized(downloadStateLock) {
                                val duringCleanup = cacheCleanupMediaIds.containsKey(download.media.mediaId)
                                val stillCurrent = !duringCleanup && attemptedFileId == download.fileId &&
                                    activeDownloadRequests[download.fileId] == requestId
                                if (!duringCleanup) clearDownloadRequest(download.fileId, requestId)
                                if (stillCurrent && visibleMediaIds.containsKey(download.media.mediaId) &&
                                    clientId == id && !logoutInProgress.get() && !closeRequested.get()
                                ) {
                                    failedDownloads[attemptedFileId] = true
                                    true
                                } else {
                                    false
                                }
                            }
                            if (markFailure) {
                                val itemId = attemptedItemId
                                val remoteFileId = attemptedRemoteId
                                val remoteUniqueId = attemptedRemoteUniqueId
                                if (itemId != null && remoteFileId != null && remoteUniqueId != null) {
                                    try {
                                        // Never mark a different row through a reused numeric file ID.
                                        when (download.kind) {
                                            DownloadKind.THUMBNAIL ->
                                                mediaDao.markThumbnailDownloadFailedForIdentity(
                                                    itemId = itemId,
                                                    remoteUniqueId = remoteUniqueId,
                                                    remoteFileId = remoteFileId,
                                                    fileId = attemptedFileId,
                                                    state = DownloadState.FAILED,
                                                )
                                            DownloadKind.FULL -> mediaDao.markDownloadFailedForIdentity(
                                                itemId = itemId,
                                                remoteUniqueId = remoteUniqueId,
                                                remoteFileId = remoteFileId,
                                                fileId = attemptedFileId,
                                                state = DownloadState.FAILED,
                                            )
                                        }
                                    } catch (_: Exception) {
                                        // The in-memory failure state remains bounded; a later
                                        // visible-window retry can reconcile the durable row.
                                    }
                                }
                            }
                        } catch (error: LinkageError) {
                            if (!cacheCleanupMediaIds.containsKey(download.media.mediaId)) {
                                clearDownloadRequest(download.fileId, requestId)
                            }
                        }
                    }
                }
            }
        }
        val expectedClientId = clientId
        scope.launch {
            if (clientId != expectedClientId) return@launch
            val snapshot = visibleItems.values.toList()
            if (clientId == expectedClientId && snapshot.isNotEmpty()) setVisibleItems(snapshot)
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

    private fun selectIdentityMatch(
        nativeItems: List<MediaItemEntity>,
        uniqueItems: List<MediaItemEntity>,
        remoteFileItems: List<MediaItemEntity>,
        remoteFileId: String,
        remoteUniqueId: String,
        fileId: Int,
        thumbnail: Boolean,
    ): MediaItemEntity? {
        fun nativeId(item: MediaItemEntity): Int =
            if (thumbnail) item.thumbnailFileId else item.tdlibFileId

        fun uniqueId(item: MediaItemEntity): String =
            if (thumbnail) item.thumbnailRemoteUniqueId else item.remoteUniqueId

        fun remoteId(item: MediaItemEntity): String =
            if (thumbnail) item.thumbnailRemoteFileId else item.remoteFileId

        val nativeMatches = if (fileId > 0) {
            // Local rows participate in collision detection even though they are not update targets.
            nativeItems.filter { nativeId(it) == fileId }
        } else {
            emptyList()
        }
        if (nativeMatches.size > 1) throw IllegalStateException("The numeric file ID is ambiguous.")
        val nativeMatch = nativeMatches.singleOrNull()
        if (nativeMatch != null) {
            if (uniqueId(nativeMatch) != remoteUniqueId ||
                remoteId(nativeMatch).isNotEmpty() && remoteId(nativeMatch) != remoteFileId
            ) {
                throw IllegalStateException(
                    "The numeric file ID belongs to a different persistent identity.",
                )
            }
        }
        val uniqueMatches = uniqueItems.filter { uniqueId(it) == remoteUniqueId }
        val matches = (nativeMatches + uniqueMatches).distinctBy { it.id }
        if (matches.size > 1) throw IllegalStateException("The file identity matches multiple gallery rows.")
        val match = matches.singleOrNull() ?: return null
        if (isUnverifiedLegacyNumericIdentity(
                nativeId(match),
                uniqueId(match),
                remoteId(match),
            )
        ) {
            throw IllegalStateException("The legacy numeric identity must be refreshed before a file update.")
        }
        // remote.id is a download resolver, not a substitute for unique_id row matching. If it
        // belongs to another row, reject the update instead of choosing the native or unique match.
        if (remoteFileItems.any { it.id != match.id }) {
            throw IllegalStateException("The remote file ID belongs to a different gallery row.")
        }
        require(!match.isLocalCopy && !match.id.startsWith("local:") &&
            !match.id.startsWith("portable:")
        ) { "The file identity belongs to a protected local row." }
        if (!isValidRemoteUniqueId(uniqueId(match)) ||
            remoteId(match).isNotEmpty() && !isValidRemoteId(remoteId(match)) ||
            remoteId(match).isNotEmpty() && remoteId(match) != remoteFileId
        ) {
            throw IllegalStateException("The cached file identity is malformed or has changed.")
        }
        return match
    }

    private suspend fun applyFile(
        file: JSONObject,
        expectedClientId: Int,
        expectedItemId: String? = null,
        expectedRemoteFileId: String? = null,
        expectedRemoteUniqueId: String? = null,
        expectedRequestId: Long? = null,
    ): Boolean {
        if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return false
        val fileId = file.optInt("id", 0)
        val remote = file.optJSONObject("remote")
        val remoteFileId = remote?.optString("id", "").orEmpty()
        val remoteUniqueId = remote?.optString("unique_id", "").orEmpty()
        if (expectedRemoteFileId != null &&
            !isExpectedRemoteFile(remoteFileId, expectedRemoteFileId)
        ) return false
        if (expectedRemoteUniqueId != null &&
            !isExpectedRemoteUniqueFile(remoteUniqueId, expectedRemoteUniqueId)
        ) return false
        val expectedItem = if (expectedItemId != null) {
            mediaDao.itemById(expectedItemId)
        } else {
            null
        }
        if (expectedItemId != null && expectedItem == null) return false
        if (expectedItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true) return false
        if (expectedRequestId != null && cancelRequestedDownloadRequests.containsKey(expectedRequestId)) {
            return false
        }
        // Every gallery file update must have both a persistent identity and a valid native ID.
        // A process-local numeric ID alone is not sufficient because TDLib can reuse it after restart.
        if (!isPersistentRemoteFileIdentity(fileId, remoteFileId, remoteUniqueId) ||
            !isDownloadableRemoteId(remoteFileId)
        ) return false
        val requestIsCurrent = expectedRequestId == null || synchronized(downloadStateLock) {
            activeDownloadRequests[fileId] == expectedRequestId
        }
        if (!requestIsCurrent) return false

        if (expectedItem?.let { it.isLocalCopy || it.id.startsWith("local:") || it.id.startsWith("portable:") } == true) {
            return false
        }
        // A numeric ID is process-local and may be reused. Check both lookup forms and both
        // variants before accepting either one: a conflicting numeric owner or duplicate
        // persistent match fails closed instead of being ignored in favor of the other lookup.
        val nativeFullItems = mediaDao.itemsByFileId(fileId)
        val nativeThumbnailItems = mediaDao.itemsByThumbnailFileId(fileId)
        val uniqueFullItems = mediaDao.itemsByRemoteUniqueId(remoteUniqueId)
        val uniqueThumbnailItems = mediaDao.itemsByThumbnailRemoteUniqueId(remoteUniqueId)
        val remoteFullItems = mediaDao.itemsByRemoteFileId(remoteFileId)
        val remoteThumbnailItems = mediaDao.itemsByThumbnailRemoteFileId(remoteFileId)
        fun requireUniqueOwners(items: List<MediaItemEntity>, description: String) {
            require(items.distinctBy { it.id }.size <= 1) {
                "The $description identity is ambiguous across gallery rows."
            }
        }
        requireUniqueOwners(nativeFullItems + nativeThumbnailItems, "numeric file")
        requireUniqueOwners(uniqueFullItems + uniqueThumbnailItems, "persistent unique")
        requireUniqueOwners(remoteFullItems + remoteThumbnailItems, "remote file")
        val fullMatch = selectIdentityMatch(
            nativeItems = nativeFullItems,
            uniqueItems = uniqueFullItems,
            remoteFileItems = remoteFullItems,
            remoteFileId = remoteFileId,
            remoteUniqueId = remoteUniqueId,
            fileId = fileId,
            thumbnail = false,
        )
        val thumbnailMatch = selectIdentityMatch(
            nativeItems = nativeThumbnailItems,
            uniqueItems = uniqueThumbnailItems,
            remoteFileItems = remoteThumbnailItems,
            remoteFileId = remoteFileId,
            remoteUniqueId = remoteUniqueId,
            fileId = fileId,
            thumbnail = true,
        )
        validateFileIdentityMatches(
            fullMatchId = fullMatch?.id,
            thumbnailMatchId = thumbnailMatch?.id,
            expectedItemId = expectedItemId,
        )
        val fullItem = fullMatch
        val thumbnailItem = thumbnailMatch
        if (fullItem == null && thumbnailItem == null) return false
        if (fullItem != null && fullItem.tdlibFileId != 0 && fullItem.tdlibFileId != fileId ||
            thumbnailItem != null && thumbnailItem.thumbnailFileId != 0 &&
            thumbnailItem.thumbnailFileId != fileId
        ) {
            throw IllegalStateException("The file identity changed before it could be applied.")
        }
        val local = file.optJSONObject("local") ?: return false
        val path = local.optString("path", "").takeIf { it.isNotEmpty() }
        val completed = local.optBoolean("is_downloading_completed", false)
        val active = local.optBoolean("is_downloading_active", false)
        if (completed && (path == null || !File(path).isFile || File(path).length() <= 0L)) {
            // A late completion update must not resurrect a path after cache cleanup deleted it.
            return false
        }
        fun downloadUpdate(item: MediaItemEntity, thumbnail: Boolean): MediaDownloadUpdate? {
            val currentPath = if (thumbnail) item.thumbnailPath else item.localPath
            return when {
                completed && path != null -> {
                    val dimensions = readDimensions(path, item.mimeType)
                    MediaDownloadUpdate(
                        itemId = item.id,
                        remoteUniqueId = remoteUniqueId,
                        remoteFileId = remoteFileId,
                        fileId = fileId,
                        path = path,
                        state = DownloadState.DOWNLOADED,
                        width = dimensions.first,
                        height = dimensions.second,
                    )
                }
                active -> MediaDownloadUpdate(
                    itemId = item.id,
                    remoteUniqueId = remoteUniqueId,
                    remoteFileId = remoteFileId,
                    fileId = fileId,
                    path = currentPath,
                    state = DownloadState.DOWNLOADING,
                )
                else -> null
            }
        }
        val fullUpdate = fullItem?.let { downloadUpdate(it, thumbnail = false) }
        val thumbnailUpdate = thumbnailItem?.let { downloadUpdate(it, thumbnail = true) }
        if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return false
        if (fullItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true ||
            thumbnailItem?.let { cacheCleanupMediaIds.containsKey(it.id) } == true
        ) return false
        val applied = if (fullUpdate != null || thumbnailUpdate != null) {
            mediaDao.applyDownloadForIdentity(fullUpdate, thumbnailUpdate)
        } else {
            false
        }
        if (clientId != expectedClientId) return false
        if (completed && applied) {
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
            if (expectedRequestId == null) {
                // Asynchronous file updates may complete an unowned download. Never clear state
                // belonging to an active request; its worker owns that request's lifecycle.
                synchronized(downloadStateLock) {
                    fun clearIfUnowned(id: Int) {
                        if (activeDownloadRequests[id] == null) {
                            downloadRequested.remove(id, true)
                            failedDownloads.remove(id, true)
                        }
                    }
                    clearIfUnowned(fileId)
                    fullItem?.let { item ->
                        if (item.tdlibFileId != 0) clearIfUnowned(item.tdlibFileId)
                    }
                    thumbnailItem?.let { item ->
                        if (item.thumbnailFileId != 0) clearIfUnowned(item.thumbnailFileId)
                    }
                }
            }
        }
        return applied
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

    override fun close() {
        if (!closeRequested.compareAndSet(false, true)) return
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
        val media: VisibleMediaDownload,
    )

    private class PendingRequest(
        val clientId: Int,
        val body: String,
        val result: CompletableDeferred<JSONObject>,
        val allowFloodWait: Boolean,
        val sendRequest: (String) -> Unit,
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
        const val MAX_DOWNLOAD_CANCELLATION_ROUNDS = 16
        const val DOWNLOAD_LOCK_TIMEOUT_MS = 30_000L
        const val CHANNEL_SYNC_WORK = "channel-full-reconciliation"
    }
}
