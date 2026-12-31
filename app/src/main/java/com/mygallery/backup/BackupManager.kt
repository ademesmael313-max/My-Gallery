package com.mygallery.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.mygallery.core.backup.BackupController
import com.mygallery.core.backup.BackupItem
import com.mygallery.core.backup.BackupSettings
import com.mygallery.core.backup.BackupSource
import com.mygallery.core.backup.BackupState
import com.mygallery.core.backup.BackupRecoveryPolicy
import com.mygallery.core.backup.backupCaption
import com.mygallery.core.backup.backupIdempotencyToken
import com.mygallery.core.domain.DeletionConfirmation
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.data.local.BackupItemEntity
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.toBackupItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaDao: MediaDao,
    private val tdlibController: TdlibController,
) : BackupController {
    private val preferences = context.getSharedPreferences("device-backup", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(
        BackupSettings(
            wifiOnly = preferences.getBoolean(KEY_WIFI_ONLY, true),
            chargingOnly = preferences.getBoolean(KEY_CHARGING_ONLY, false),
            paused = preferences.getBoolean(KEY_PAUSED, false),
        ),
    )
    private val processMutex = Mutex()
    private val restoreScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var restoreJob: Job? = null

    override val settings: StateFlow<BackupSettings> = mutableSettings.asStateFlow()
    override val backups: Flow<List<BackupItem>> = mediaDao.observeBackups()
        .map { entities -> entities.map { it.toBackupItem() } }

    val isPaused: Boolean
        get() = mutableSettings.value.paused

    /** Distinguishes transient failures from ordinary queue drainage for worker backoff. */
    @Volatile
    var lastRunHadRetryableFailure: Boolean = false
        private set

    override suspend fun enqueue(sources: List<BackupSource>) {
        if (!tdlibController.canPostDocuments()) {
            throw SecurityException(DOCUMENT_POSTING_PERMISSION_MESSAGE)
        }
        val now = System.currentTimeMillis()
        for (source in sources.distinctBy { it.uri }) {
            val existing = mediaDao.backupBySourceUri(source.uri)
            if (existing != null && existing.sourceDeletedAt == 0L) continue
            val uri = Uri.parse(source.uri)
            val directPath = uri.path?.takeIf { uri.scheme == "file" && File(it).isFile }
            val id = existing?.id ?: UUID.randomUUID().toString()
            // Re-adding a source after verified cleanup is a new backup intent. A fresh token
            // prevents the old, intentionally removed channel post from being adopted.
            val token = if (existing != null) {
                backupIdempotencyToken(UUID.randomUUID().toString())
            } else {
                backupIdempotencyToken(id)
            }
            mediaDao.replaceBackup(
                BackupItemEntity(
                    id = id,
                    sourceUri = source.uri,
                    sourcePath = directPath,
                    stagedPath = null,
                    fileName = source.displayName.ifBlank { uri.lastPathSegment.orEmpty() },
                    idempotencyToken = token,
                    sendAttempted = false,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        schedule()
    }

    override suspend fun retry(backupId: String) = processMutex.withLock {
        val record = mediaDao.backupById(backupId)
            ?: throw IllegalArgumentException("Backup record not found.")
        if (record.state == BackupState.VERIFIED.name) return@withLock
        val retryState = BackupRecoveryPolicy.retryState(
            state = BackupState.valueOf(record.state),
            sendAttempted = record.sendAttempted,
            remoteMessageId = record.remoteMessageId,
        )
        mediaDao.replaceBackup(
            record.copy(
                // An attempted row stays reconcile-only. A known pre-send failure can retry safely.
                state = retryState.name,
                progress = if (retryState == BackupState.RECONCILE) record.progress else 0,
                errorMessage = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        schedule(replace = true)
    }

    override suspend fun sendAgain(backupId: String) = processMutex.withLock {
        if (isPaused) throw CancellationException("Backup is paused")
        val record = mediaDao.backupById(backupId)
            ?: throw IllegalArgumentException("Backup record not found.")
        if (record.state == BackupState.VERIFIED.name || record.state == BackupState.DUPLICATE.name) {
            throw IllegalStateException("A verified or duplicate backup cannot be sent again.")
        }
        if (record.state != BackupState.RECONCILE.name && record.state != BackupState.FAILED.name) {
            throw IllegalStateException("Wait until the current backup attempt has stopped.")
        }

        var current = record
        val token = current.idempotencyToken.takeIf { it.isNotBlank() }
            ?: backupIdempotencyToken(current.id).also { generated ->
                current = current.copy(idempotencyToken = generated)
                mediaDao.replaceBackup(current)
            }
        val staged = stageAndHash(current)
        current = staged.first
        val sourceFile = File(
            current.stagedPath ?: current.sourcePath
                ?: throw IllegalStateException("The selected file is unavailable."),
        )
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            throw IllegalStateException("The selected file is unavailable.")
        }

        // A persisted persistent server ID is the strongest recovery hint. Temporary IDs stay
        // hints only; if verification fails, keep the attempt marker and use marker lookup.
        if (isPersistentTdlibMessageId(current.remoteMessageId)) {
            try {
                val uploaded = tdlibController.verifyDocument(
                    messageId = current.remoteMessageId,
                    expectedSize = sourceFile.length(),
                )
                markVerified(current, uploaded, sourceFile.length())
                return@withLock
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                current = current.copy(
                    remoteMessageId = 0L,
                    sendAttempted = true,
                    state = BackupState.RECONCILE.name,
                    errorMessage = RECONCILE_MESSAGE,
                    updatedAt = System.currentTimeMillis(),
                )
                mediaDao.replaceBackup(current)
            }
        }

        // The explicit action still reconciles first. A null result is only an authorization to
        // queue the confirmed override; it is never treated as proof by an automatic retry.
        val beforeLookup = current
        val lookup = lookupExisting(current, token, sourceFile.length())
        current = lookup.record
        if (lookup.uploaded != null) {
            markVerified(current, lookup.uploaded, sourceFile.length())
            return@withLock
        }

        val latest = mediaDao.backupById(current.id)
            ?: throw IllegalStateException("The backup record no longer exists; upload cancelled.")
        if (isPaused) throw CancellationException("Backup is paused")
        val attemptChanged = latest.remoteMessageId != beforeLookup.remoteMessageId ||
            latest.sendAttempted != beforeLookup.sendAttempted ||
            latest.state == BackupState.UPLOADING.name && beforeLookup.state != BackupState.UPLOADING.name
        if (attemptChanged) {
            mediaDao.replaceBackup(
                latest.copy(
                    state = BackupState.RECONCILE.name,
                    errorMessage = RECONCILE_MESSAGE,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            throw IllegalStateException("The earlier attempt changed during reconciliation; check again.")
        }
        mediaDao.replaceBackup(
            latest.copy(
                state = BackupState.PENDING.name,
                sendAttempted = false,
                remoteMessageId = 0L,
                remoteUniqueId = "",
                remoteFileId = "",
                progress = 0,
                errorMessage = null,
                verifiedAt = 0L,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        schedule(replace = true)
    }

    override suspend fun pause() {
        val saved = withContext(Dispatchers.IO) {
            preferences.edit().putBoolean(KEY_PAUSED, true).commit()
        }
        if (!saved) throw IllegalStateException("The backup pause state could not be saved.")
        mutableSettings.value = mutableSettings.value.copy(paused = true)
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        mediaDao.markUploadingForReconciliation(PAUSE_MESSAGE, System.currentTimeMillis())
    }

    override suspend fun resume() {
        val saved = withContext(Dispatchers.IO) {
            preferences.edit().putBoolean(KEY_PAUSED, false).commit()
        }
        if (!saved) throw IllegalStateException("The backup resume state could not be saved.")
        mutableSettings.value = mutableSettings.value.copy(paused = false)
        schedule(replace = true)
    }

    override fun updateSettings(settings: BackupSettings) {
        val next = settings.copy(paused = mutableSettings.value.paused)
        preferences.edit()
            .putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            .putBoolean(KEY_CHARGING_ONLY, next.chargingOnly)
            .apply()
        mutableSettings.value = next
        if (next.paused) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        } else {
            schedule(replace = true)
        }
    }

    /** Re-enqueues durable work after a process restart without overriding a user pause. */
    @Synchronized
    fun restoreAfterRestart() {
        restoreJob?.cancel()
        restoreJob = restoreScope.launch {
            // WorkManager's custom Hilt factory is initialized during application startup.
            delay(1_500L)
            if (isPaused) {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            } else {
                schedule(replace = true)
            }
        }
    }

    /**
     * Drains one bounded batch of each durable queue. Returns true when WorkManager should make a
     * later pass. Ambiguous records never become new sends here.
     */
    suspend fun processPending(): Boolean = processMutex.withLock {
        if (isPaused) {
            lastRunHadRetryableFailure = false
            return@withLock false
        }
        var retryRequested = false
        var retryableFailure = false
        lastRunHadRetryableFailure = false

        val reconciling = mediaDao.reconciliationBackups(limit = 100)
        for (record in reconciling) {
            if (isPaused) break
            val outcome = process(record)
            retryRequested = outcome.retry || retryRequested
            retryableFailure = outcome.retryableFailure || retryableFailure
        }

        val pending = mediaDao.pendingBackups(limit = 100)
        for (record in pending) {
            if (isPaused) break
            val outcome = process(record)
            retryRequested = outcome.retry || retryRequested
            retryableFailure = outcome.retryableFailure || retryableFailure
        }

        lastRunHadRetryableFailure = retryableFailure
        retryRequested || reconciling.size == 100 || pending.size == 100
    }

    /** Returns whether a later pass is useful and whether it is a transient failure. */
    private suspend fun process(record: BackupItemEntity): ProcessOutcome {
        if (isPaused || record.state == BackupState.VERIFIED.name ||
            record.state == BackupState.DUPLICATE.name
        ) return ProcessOutcome(retry = false)

        var current = record
        try {
            val token = current.idempotencyToken.takeIf { it.isNotBlank() }
                ?: backupIdempotencyToken(current.id).also { generated ->
                    current = current.copy(idempotencyToken = generated)
                    mediaDao.replaceBackup(current)
                }
            val staged = stageAndHash(current)
            current = staged.first
            val sourceFile = File(
                current.stagedPath ?: current.sourcePath
                    ?: throw IllegalStateException("The selected file is unavailable."),
            )
            if (!sourceFile.isFile || sourceFile.length() <= 0L) {
                throw IllegalStateException("The selected file is unavailable.")
            }

            val mustReconcile = BackupRecoveryPolicy.mayHaveBeenSent(
                state = BackupState.valueOf(current.state),
                sendAttempted = current.sendAttempted,
                remoteMessageId = current.remoteMessageId,
            )

            // A persistent server message ID is the strongest recovery hint. Temporary IDs remain
            // hints only; marker/local history recovers and resolves them instead.
            if (isPersistentTdlibMessageId(current.remoteMessageId)) {
                val uploaded = try {
                    tdlibController.verifyDocument(
                        messageId = current.remoteMessageId,
                        expectedSize = sourceFile.length(),
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Forget only an unverified ID. Keep sendAttempted and use marker recovery
                    // before considering any new send.
                    current = current.copy(
                        remoteMessageId = 0L,
                        sendAttempted = true,
                        state = BackupState.RECONCILE.name,
                        errorMessage = UserErrorMessage.from(error, RECONCILE_MESSAGE),
                        updatedAt = System.currentTimeMillis(),
                    )
                    mediaDao.replaceBackup(current)
                    null
                }
                if (uploaded != null) {
                    markVerified(current, uploaded, sourceFile.length())
                    return ProcessOutcome(retry = false)
                }
            }

            // Always reconcile the stable marker before a new send. This is also the final check
            // after an explicit user-confirmed send-again action.
            val lookup = lookupExisting(current, token, sourceFile.length())
            current = lookup.record
            if (lookup.uploaded != null) {
                markVerified(current, lookup.uploaded, sourceFile.length())
                return ProcessOutcome(retry = false)
            }

            // Re-read the row after network I/O. Pause or another recovery path may have changed
            // it while the lookup was in flight; never overwrite that newer state with a send.
            val latest = mediaDao.backupById(current.id)
                ?: throw IllegalStateException("The backup record no longer exists; upload cancelled.")
            if (latest.sendAttempted || latest.remoteMessageId != 0L ||
                latest.state == BackupState.UPLOADING.name || latest.state == BackupState.RECONCILE.name
            ) {
                current = latest.copy(
                    stagedPath = current.stagedPath,
                    contentHash = current.contentHash,
                )
                if (isPersistentTdlibMessageId(latest.remoteMessageId)) {
                    try {
                        val uploaded = tdlibController.verifyDocument(
                            messageId = latest.remoteMessageId,
                            expectedSize = sourceFile.length(),
                        )
                        markVerified(current, uploaded, sourceFile.length())
                        return ProcessOutcome(retry = false)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        current = current.copy(
                            remoteMessageId = 0L,
                            sendAttempted = true,
                            state = BackupState.RECONCILE.name,
                            errorMessage = UserErrorMessage.from(error, RECONCILE_MESSAGE),
                            updatedAt = System.currentTimeMillis(),
                        )
                        mediaDao.replaceBackup(current)
                        return ProcessOutcome(retry = true, retryableFailure = true)
                    }
                }
                current = current.copy(
                    state = BackupState.RECONCILE.name,
                    errorMessage = RECONCILE_MESSAGE,
                    updatedAt = System.currentTimeMillis(),
                )
                mediaDao.replaceBackup(current)
                return ProcessOutcome(retry = true, retryableFailure = true)
            }

            if (mustReconcile || BackupRecoveryPolicy.mayHaveBeenSent(
                    state = BackupState.valueOf(current.state),
                    sendAttempted = current.sendAttempted,
                    remoteMessageId = current.remoteMessageId,
                )
            ) {
                // TDLib may still be restoring an outgoing message, or the network may have hidden
                // the response. No matching result is not proof that it was not sent.
                current = current.copy(
                    state = BackupState.RECONCILE.name,
                    errorMessage = RECONCILE_MESSAGE,
                    updatedAt = System.currentTimeMillis(),
                )
                mediaDao.replaceBackup(current)
                return ProcessOutcome(retry = true, retryableFailure = true)
            }

            val hash = staged.second
            val verifiedDuplicate = mediaDao.verifiedBackupByHash(hash, current.id)
            if (verifiedDuplicate != null) {
                markDuplicate(current, hash, verifiedDuplicate)
                return ProcessOutcome(retry = false)
            }
            val activeDuplicate = mediaDao.activeBackupsByHash(hash, current.id)
                .firstOrNull { shouldWaitForDuplicate(current, it) }
            if (activeDuplicate != null) {
                // Do not delete this row's immutable stage while the other copy is still active
                // or ambiguous. A later pass can mark it duplicate after verification.
                current = current.copy(
                    state = BackupState.PENDING.name,
                    errorMessage = "Waiting for the matching queued upload to be verified.",
                    updatedAt = System.currentTimeMillis(),
                )
                mediaDao.replaceBackup(current)
                return ProcessOutcome(retry = true)
            }

            current = current.copy(
                progress = 5,
                errorMessage = null,
                contentHash = hash,
                updatedAt = System.currentTimeMillis(),
            )
            mediaDao.replaceBackup(current)
            checkNotPaused()

            val uploaded = tdlibController.uploadDocument(
                path = sourceFile.absolutePath,
                fileName = current.fileName,
                mimeType = mimeType(current),
                onProgress = { progress ->
                    current = recordProgress(current, progress)
                    current = persistForPause(current)
                    checkNotPaused()
                },
                onMessageSent = { messageId ->
                    current = recordMessageSent(current, messageId)
                    current = persistForPause(current)
                    checkNotPaused()
                },
                caption = backupCaption(current.fileName, token),
                onSendStarted = {
                    // This Room write precedes JsonClient.send. If the process dies afterwards,
                    // the row is explicitly reconcile-only rather than looking like a new item.
                    current = current.copy(
                        state = BackupState.UPLOADING.name,
                        sendAttempted = true,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                    current = persistForPause(current)
                    checkNotPaused()
                },
            )
            markVerified(current, uploaded, sourceFile.length())
            return ProcessOutcome(retry = false)
        } catch (error: CancellationException) {
            val mayHaveSent = BackupRecoveryPolicy.mayHaveBeenSent(
                state = BackupState.valueOf(current.state),
                sendAttempted = current.sendAttempted,
                remoteMessageId = current.remoteMessageId,
            )
            val state = BackupRecoveryPolicy.cancellationState(
                state = BackupState.valueOf(current.state),
                sendAttempted = current.sendAttempted,
                remoteMessageId = current.remoteMessageId,
                paused = isPaused,
            )
            mediaDao.replaceBackup(
                current.copy(
                    state = state.name,
                    errorMessage = if (mayHaveSent) PAUSE_MESSAGE else current.errorMessage,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            throw error
        } catch (error: Exception) {
            val currentState = BackupState.valueOf(current.state)
            val mayHaveSent = BackupRecoveryPolicy.mayHaveBeenSent(
                state = currentState,
                sendAttempted = current.sendAttempted,
                remoteMessageId = current.remoteMessageId,
            )
            val permanent = isPermanentFailure(error)
            val failureState = BackupRecoveryPolicy.failureState(
                state = currentState,
                sendAttempted = current.sendAttempted,
                remoteMessageId = current.remoteMessageId,
                permanent = permanent,
            )
            mediaDao.replaceBackup(
                current.copy(
                    state = failureState.name,
                    errorMessage = UserErrorMessage.from(
                        error,
                        "Backup could not be completed. Your local file was kept; try again or reconcile the previous attempt.",
                    ),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            // Permission failures wait for the user. Known pre-send transport failures stay RETRY
            // for bounded backoff; ambiguous sends stay reconcile-only and never send automatically.
            val retry = !permanent && (error !is SecurityException || !mayHaveSent)
            return ProcessOutcome(retry = retry, retryableFailure = retry)
        }
    }

    private suspend fun lookupExisting(
        initial: BackupItemEntity,
        token: String,
        expectedSize: Long,
    ): LookupResult {
        var current = initial
        val uploaded = tdlibController.findUploadedDocument(
            idempotencyToken = token,
            expectedSize = expectedSize,
            onProgress = { progress ->
                current = recordProgress(current, progress)
                current = persistForPause(current)
                checkNotPaused()
            },
            onMessageSent = { messageId ->
                current = recordMessageSent(current, messageId)
                current = persistForPause(current)
                checkNotPaused()
            },
        )
        return LookupResult(current, uploaded)
    }

    private data class LookupResult(
        val record: BackupItemEntity,
        val uploaded: UploadedDocument?,
    )

    private data class ProcessOutcome(
        val retry: Boolean,
        val retryableFailure: Boolean = false,
    )

    private fun isPermanentFailure(error: Exception): Boolean {
        if (error is SecurityException || error is IllegalArgumentException) return true
        val message = error.message.orEmpty().lowercase()
        return listOf(
            "selected file",
            "selected folder",
            "source file",
            "staging directory",
            "backup record no longer",
            "eligible device",
            "too many possible",
        ).any { message.contains(it) }
    }

    private fun shouldWaitForDuplicate(current: BackupItemEntity, duplicate: BackupItemEntity): Boolean {
        if (duplicate.state == BackupState.FAILED.name || duplicate.state == BackupState.DUPLICATE.name ||
            duplicate.state == BackupState.VERIFIED.name
        ) return false
        if (duplicate.state == BackupState.UPLOADING.name || duplicate.state == BackupState.RECONCILE.name ||
            duplicate.sendAttempted || duplicate.remoteMessageId != 0L
        ) return true
        // Pending rows use a stable order. The earliest copy proceeds; later copies wait and
        // become DUPLICATE only after the first copy is verified.
        return duplicate.createdAt < current.createdAt ||
            duplicate.createdAt == current.createdAt && duplicate.id < current.id
    }

    private fun recordProgress(current: BackupItemEntity, progress: Int): BackupItemEntity =
        current.copy(progress = progress, updatedAt = System.currentTimeMillis())

    private fun recordMessageSent(current: BackupItemEntity, messageId: Long): BackupItemEntity {
        // Keep a temporary ID as a recovery hint, but never treat it as a persistent remote ID.
        if (messageId == 0L) return current
        return current.copy(
            remoteMessageId = messageId,
            state = BackupState.UPLOADING.name,
            sendAttempted = true,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** Persists the exact callback row and prevents an in-flight callback from undoing pause. */
    private suspend fun persistForPause(current: BackupItemEntity): BackupItemEntity {
        val saved = if (isPaused && current.sendAttempted &&
            current.state != BackupState.VERIFIED.name && current.state != BackupState.DUPLICATE.name
        ) {
            current.copy(
                state = BackupState.RECONCILE.name,
                errorMessage = PAUSE_MESSAGE,
                updatedAt = System.currentTimeMillis(),
            )
        } else {
            current
        }
        mediaDao.replaceBackup(saved)
        return saved
    }

    private fun checkNotPaused() {
        if (isPaused) throw CancellationException("Backup is paused")
    }

    private suspend fun markDuplicate(
        current: BackupItemEntity,
        hash: String,
        duplicate: BackupItemEntity,
    ) {
        val duplicateStage = current.stagedPath
        val updated = current.copy(
            state = BackupState.DUPLICATE.name,
            progress = 100,
            errorMessage = "Duplicate of verified upload: ${duplicate.fileName}",
            contentHash = hash,
            stagedPath = null,
            updatedAt = System.currentTimeMillis(),
        )
        mediaDao.replaceBackup(updated)
        duplicateStage?.let { File(it).delete() }
    }

    private suspend fun markVerified(
        current: BackupItemEntity,
        uploaded: UploadedDocument,
        expectedSize: Long,
    ) {
        require(isPersistentTdlibMessageId(uploaded.messageId)) {
            "TDLib did not return a persistent uploaded message ID."
        }
        require(
            isValidRemoteUniqueId(uploaded.remoteUniqueId) &&
                isDownloadableRemoteId(uploaded.remoteFileId),
        ) { "TDLib did not return a complete downloadable remote file identity." }
        require(current.remoteUniqueId.isEmpty() || current.remoteUniqueId == uploaded.remoteUniqueId) {
            "The verified upload changed the backup remote unique ID."
        }
        require(current.remoteFileId.isEmpty() || current.remoteFileId == uploaded.remoteFileId) {
            "The verified upload changed the backup remote.id."
        }
        require(uploaded.byteCount == expectedSize) {
            "The uploaded document size does not match the source; the local file was kept."
        }
        val uploadedPath = current.stagedPath
        val stageRetained = uploadedPath?.takeIf { it != current.sourcePath }?.let { path ->
            val file = File(path)
            file.exists() && !file.delete()
        } == true
        val verified = current.copy(
            state = BackupState.VERIFIED.name,
            progress = 100,
            errorMessage = null,
            remoteMessageId = uploaded.messageId,
            remoteUniqueId = uploaded.remoteUniqueId,
            remoteFileId = uploaded.remoteFileId,
            verifiedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            // A staged copy is disposable after verification; the picked original is not. If its
            // deletion fails, retain the path so Free up space can retry instead of forgetting it.
            stagedPath = when {
                uploadedPath == current.sourcePath -> uploadedPath
                stageRetained -> uploadedPath
                else -> null
            },
        )
        mediaDao.replaceBackup(verified)
    }

    /** Returns the record with its staging path/hash and the computed content hash. */
    private suspend fun stageAndHash(record: BackupItemEntity): Pair<BackupItemEntity, String> {
        val existingStage = record.stagedPath?.takeIf { path ->
            path != record.sourcePath && File(path).isFile && isStagingFile(File(path))
        }
        // Always upload an immutable snapshot. The picked original remains the cleanup target.
        val path = existingStage ?: copyToStaging(record)
        val hash = sha256(File(path))
        val updated = record.copy(
            stagedPath = path,
            contentHash = hash,
            updatedAt = System.currentTimeMillis(),
        )
        val saved = persistForPause(updated)
        return saved to hash
    }

    private fun copyToStaging(record: BackupItemEntity): String {
        val sourceUri = Uri.parse(record.sourceUri)
        if (sourceUri.scheme == "file") {
            val sourceFile = sourceUri.path?.let(::File)
                ?: throw IllegalStateException("The selected file path is unavailable.")
            if (!sourceFile.isFile || isProtectedCacheFile(sourceFile) || isStagingFile(sourceFile)) {
                throw SecurityException("This file is not an eligible device backup source.")
            }
        }
        val input = if (sourceUri.scheme == "file") {
            sourceUri.path?.let { File(it) }?.inputStream()
        } else {
            context.contentResolver.openInputStream(sourceUri)
        } ?: throw IllegalStateException("The selected folder item could not be opened.")
        val attemptDirectory = File(
            context.filesDir,
            "backup-staging/${record.id}/${UUID.randomUUID()}",
        )
        if (!attemptDirectory.mkdirs() && !attemptDirectory.isDirectory) {
            input.close()
            throw IllegalStateException("The backup staging directory could not be created.")
        }
        val safeName = record.fileName.replace(Regex("[/\\\\\\p{Cntrl}]"), "_")
            .let { if (it.isBlank() || it == "." || it == "..") "photo" else it }
        // A unique attempt directory plus the original basename prevents a crash during copy from
        // leaving a partial file at the path committed to Room, without renaming the document.
        val output = File(attemptDirectory, safeName)
        try {
            input.use { source ->
                output.outputStream().use { target -> source.copyTo(target) }
            }
        } catch (error: Exception) {
            output.delete()
            attemptDirectory.delete()
            throw error
        }
        return output.absolutePath
    }

    override suspend fun freeUpSpace(backupId: String, confirmationGranted: Boolean) {
        DeletionConfirmation.requireConfirmed(confirmationGranted)
        // A pre-Phase-4 verified row may have only unique_id. Recover remote.id only from an
        // unambiguous synced channel identity; otherwise the cleanup guard still fails closed.
        mediaDao.backfillBackupRemoteIds()
        val record = mediaDao.backupById(backupId)
            ?: throw IllegalArgumentException("Backup record not found.")
        if (!BackupRecoveryPolicy.canDeleteVerifiedSource(
                state = BackupState.valueOf(record.state),
                verifiedAt = record.verifiedAt,
            ) || !isValidRemoteUniqueId(record.remoteUniqueId) ||
                !isDownloadableRemoteId(record.remoteFileId) ||
                !isPersistentTdlibMessageId(record.remoteMessageId)
        ) {
            throw IllegalStateException("Local files can be removed only after upload verification.")
        }
        if (record.sourceDeletedAt > 0L) return
        val sourceUri = Uri.parse(record.sourceUri)
        if (sourceUri.scheme != "file" && sourceUri.scheme != "content") {
            throw IllegalStateException("This backup source is not a device file or document URI.")
        }
        if (sourceUri.scheme == "file" && record.sourcePath == null) {
            throw IllegalStateException("The original file path is unavailable; refusing cleanup.")
        }
        record.sourcePath?.let { path ->
            if (isProtectedCacheFile(File(path)) || isStagingFile(File(path))) {
                throw IllegalStateException("TDLib cache or staging files cannot be removed as device backups.")
            }
        }
        val actualHash = record.sourcePath?.let { path ->
            sha256(File(path))
        } ?: context.contentResolver.openInputStream(sourceUri)?.use { input ->
            sha256(input)
        } ?: throw IllegalStateException("The original photo is unavailable; refusing cleanup.")
        if (actualHash != record.contentHash) {
            throw IllegalStateException("The original changed after upload; refusing cleanup.")
        }

        val stagedPath = record.stagedPath
        if (stagedPath != null && stagedPath != record.sourcePath) {
            val staged = File(stagedPath)
            if (staged.exists() && !staged.delete()) {
                throw IllegalStateException("The staged backup copy could not be deleted.")
            }
        }

        // Content URI deletion requires the persistable write grant. A file source must have a
        // concrete path; never acknowledge cleanup for an unsupported or missing deletion target.
        val sourcePath = record.sourcePath
        when {
            sourcePath != null -> {
                val file = File(sourcePath)
                if (file.exists() && !file.delete()) {
                    throw IllegalStateException("The original photo could not be deleted.")
                }
            }
            sourceUri.scheme == "content" -> {
                val deleted = DocumentsContract.deleteDocument(
                    context.contentResolver,
                    sourceUri,
                )
                if (!deleted) {
                    throw IllegalStateException("The original photo could not be deleted.")
                }
            }
            else -> throw IllegalStateException("The original photo could not be deleted.")
        }
        mediaDao.replaceBackup(
            record.copy(
                sourceDeletedAt = System.currentTimeMillis(),
                stagedPath = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun isStagingFile(file: File): Boolean {
        val root = File(context.filesDir, "backup-staging").canonicalFile
        val canonical = file.canonicalFile
        return canonical != root && canonical.path.startsWith(root.path + File.separator)
    }

    private fun isProtectedCacheFile(file: File): Boolean {
        val canonical = file.canonicalFile
        val roots = listOf(
            File(context.filesDir, "tdlib-files").canonicalFile,
            context.getDir("tdlib", Context.MODE_PRIVATE).canonicalFile,
        )
        return roots.any { root ->
            canonical == root || canonical.path.startsWith(root.path + File.separator)
        }
    }

    private fun schedule(replace: Boolean = false) {
        val current = mutableSettings.value
        if (current.paused) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (current.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresCharging(current.chargingOnly)
            .build()
        val request = OneTimeWorkRequestBuilder<LibraryWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND,
            request,
        )
    }

    private fun mimeType(record: BackupItemEntity): String {
        val fromResolver = runCatching {
            context.contentResolver.getType(Uri.parse(record.sourceUri))
        }.getOrNull()
        return fromResolver?.takeIf { it.startsWith("image/") }
            ?: if (record.fileName.endsWith(".png", ignoreCase = true)) "image/png"
            else if (record.fileName.endsWith(".webp", ignoreCase = true)) "image/webp"
            else "image/jpeg"
    }

    private fun sha256(file: File): String = file.inputStream().use { input -> sha256(input) }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        const val WORK_NAME = "device-backup"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_CHARGING_ONLY = "charging_only"
        const val KEY_PAUSED = "paused"
        const val PAUSE_MESSAGE = "Backup paused; the next run will reconcile any interrupted send."
        const val RECONCILE_MESSAGE =
            "The previous send was interrupted. Checking for its existing channel document; no duplicate will be sent automatically."
    }
}
