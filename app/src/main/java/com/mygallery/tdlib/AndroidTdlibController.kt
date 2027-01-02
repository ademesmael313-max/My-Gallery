package com.mygallery.tdlib

import android.content.Context
import com.mygallery.backup.Phase5WorkScheduler
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.people.FaceIndexingController
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibFileRange
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.data.local.FaceDataCipher
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.PeopleDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public façade for the TDLib controller contract.
 *
 * Client, login, sync, download, upload, and deletion implementations live in separate internal
 * handlers. Shared state stays here so client generations, request ownership, and locks retain
 * a single owner. The native library is loaded explicitly before the first TDLib client use so
 * a missing or incompatible ABI becomes TdlibState.ERROR before any native method is called.
 */
@Singleton
class AndroidTdlibController @Inject constructor(
    @ApplicationContext internal val context: Context,
    internal val config: TdlibConfig,
    internal val databaseKeyStore: TdlibDatabaseKeyStore,
    internal val credentialStore: TelegramApiCredentialStore,
    internal val mediaDao: MediaDao,
    internal val peopleDao: PeopleDao,
    internal val faceDataCipher: FaceDataCipher,
    internal val faceIndexingController: FaceIndexingController,
    internal val phase5WorkScheduler: Phase5WorkScheduler,
) : TdlibController {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Serializes client replacement and app-entered credential changes. */
    internal val lifecycleMutex = Mutex()
    internal val startRequested = AtomicBoolean(false)
    internal val reconciliationMutex = Mutex()
    /** Direct item/archive operations hold this across refresh and download, not just native send. */
    internal val directDownloadMutex = Mutex()
    internal val directDownloadGeneration = AtomicLong(0L)
    internal val started = AtomicBoolean(false)
    internal val initializing = AtomicBoolean(false)
    internal val closeRequested = AtomicBoolean(false)
    internal val logoutInProgress = AtomicBoolean(false)
    internal val parametersSent = AtomicBoolean(false)
    internal val databaseEncryptionReady = AtomicBoolean(false)
    internal val requestIds = AtomicLong(0L)
    internal val pendingRequests = ConcurrentHashMap<String, PendingRequest>()
    internal val mutableState = MutableStateFlow(TdlibState())
    internal val mutableSyncState = MutableStateFlow(ChannelSyncState())

    override val state: StateFlow<TdlibState> = mutableState.asStateFlow()
    override val syncState: StateFlow<ChannelSyncState> = mutableSyncState.asStateFlow()

    /** True only after this client has completed the TDLib ready authorization transition. */
    internal val isReady: Boolean
        get() = clientId != null && readyHandledForClient == clientId &&
            !closeRequested.get() && !logoutInProgress.get()

    @Volatile
    internal var clientId: Int? = null

    @Volatile
    internal var channelId: Long? = null

    @Volatile
    internal var readyHandledForClient: Int? = null

    @Volatile
    internal var databaseKey: String? = null

    /** Credentials captured for one native client generation, not read again mid-authorization. */
    @Volatile
    internal var activeApiId: Int? = null

    @Volatile
    internal var activeApiHash: String = ""

    @Volatile
    internal var useLegacyDatabaseKey = false

    @Volatile
    internal var databaseDirectoryHasFiles = false

    internal var receiveJob: Job? = null
    internal var syncScheduleJob: Job? = null
    internal var downloadWorkersJob: Job? = null
    internal val downloadWorkersStarted = AtomicBoolean(false)
    @Volatile
    internal var downloadQueue = Channel<DownloadRequest>(Channel.UNLIMITED)
    internal val downloadStateLock = Any()
    internal val downloadRequested = ConcurrentHashMap<Int, Boolean>()
    internal val activeDownloadRequests = ConcurrentHashMap<Int, Long>()
    internal val activeDownloadRangeRequests = ConcurrentHashMap<Int, Long>()
    internal val activeDownloadRangeSpecs = ConcurrentHashMap<Long, TdlibRangeRequest>()
    internal val activeDownloadMedia = ConcurrentHashMap<Long, String>()
    internal val activeDownloadFileIds = ConcurrentHashMap<Long, Int>()
    internal val cancellingDownloadRequests = ConcurrentHashMap<Long, Boolean>()
    internal val cancelRequestedDownloadRequests = ConcurrentHashMap<Long, Boolean>()
    internal val downloadCancellations = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    internal val cacheCleanupMediaIds = ConcurrentHashMap<String, Boolean>()
    internal val downloadRequestIds = AtomicLong(0L)
    internal val visibleFileIds = ConcurrentHashMap<Int, Boolean>()
    internal val visibleMediaIds = ConcurrentHashMap<String, Boolean>()
    internal val visibleItems = ConcurrentHashMap<String, VisibleMediaDownload>()
    internal val refreshingMediaIds = ConcurrentHashMap<String, Boolean>()
    internal val refreshAttemptedMediaIds = ConcurrentHashMap<String, Boolean>()
    internal val downloadKinds = ConcurrentHashMap<Int, DownloadKind>()
    internal val failedDownloads = ConcurrentHashMap<Int, Boolean>()
    /** Progress callbacks are owned by one direct download request, never by a file ID alone. */
    internal val downloadProgressCallbacks = ConcurrentHashMap<Long, (Float) -> Unit>()

    // Public contract delegates to the responsibility-specific internal handlers.
    override fun start() = startImpl()
    override suspend fun saveTelegramApiCredentials(apiId: String, apiHash: String) =
        saveTelegramApiCredentialsImpl(apiId, apiHash)
    override suspend fun submitPhoneNumber(phoneNumber: String) = submitPhoneNumberImpl(phoneNumber)
    override suspend fun submitAuthenticationCode(code: String) = submitAuthenticationCodeImpl(code)
    override suspend fun submitPassword(password: String) = submitPasswordImpl(password)
    override suspend fun canPostDocuments(): Boolean = canPostDocumentsImpl()
    override suspend fun uploadDocument(
        path: String,
        fileName: String,
        mimeType: String,
        onProgress: suspend (Int) -> Unit,
        onMessageSent: suspend (Long) -> Unit,
        caption: String,
        onSendStarted: suspend () -> Unit,
    ): UploadedDocument = uploadDocumentImpl(
        path,
        fileName,
        mimeType,
        onProgress,
        onMessageSent,
        caption,
        onSendStarted,
    )
    override suspend fun findUploadedDocument(
        idempotencyToken: String,
        expectedSize: Long,
        onProgress: suspend (Int) -> Unit,
        onMessageSent: suspend (Long) -> Unit,
    ): UploadedDocument? = findUploadedDocumentImpl(idempotencyToken, expectedSize, onProgress, onMessageSent)
    override suspend fun verifyDocument(
        messageId: Long,
        expectedSize: Long,
    ): UploadedDocument = verifyDocumentImpl(messageId, expectedSize)
    override suspend fun deleteChannelMessages(
        chatId: Long,
        messageIds: List<Long>,
    ) = deleteChannelMessagesImpl(chatId, messageIds)
    override suspend fun downloadOriginal(fileId: Int): String? = downloadOriginalImpl(fileId)
    override suspend fun downloadOriginal(item: MediaItem): String? = downloadOriginalImpl(item)
    override suspend fun downloadOriginalWithProgress(
        item: MediaItem,
        onProgress: (Float) -> Unit,
    ): String? = downloadOriginalWithProgressImpl(item, onProgress)
    override fun cancelPlayerDownload(item: MediaItem) = cancelPlayerDownloadImpl(item)
    override suspend fun downloadOriginalRange(
        item: MediaItem,
        offset: Long,
        limit: Long,
        onProgress: (Float) -> Unit,
    ): TdlibFileRange? = downloadOriginalRangeImpl(item, offset, limit, onProgress)
    override suspend fun downloadOriginalByRemoteId(
        remoteFileId: String,
    ): String? = downloadOriginalByRemoteIdImpl(remoteFileId)
    override suspend fun cancelDownloadForItem(item: MediaItem) = cancelDownloadForItemImpl(item)
    override suspend fun <T> withCacheCleanup(
        items: List<MediaItem>,
        block: suspend () -> T,
    ): T = withCacheCleanupImpl(items, block)
    override suspend fun uploadSavedMessagesArchive(
        path: String,
        archiveId: String,
        sha256: String,
    ): SavedMessagesArchive = uploadSavedMessagesArchiveImpl(path, archiveId, sha256)
    override suspend fun listSavedMessagesArchives(): List<SavedMessagesArchive> = listSavedMessagesArchivesImpl()
    override suspend fun downloadSavedMessagesArchive(
        archive: SavedMessagesArchive,
    ): String = downloadSavedMessagesArchiveImpl(archive)
    override fun syncChannel() = syncChannelImpl()
    suspend fun reconcileChannel() = reconcileChannelImpl()
    override fun setVisibleItems(items: List<VisibleMediaDownload>) = setVisibleItemsImpl(items)
    override fun logout() = logoutImpl()
    override fun close() = closeImpl()
}
