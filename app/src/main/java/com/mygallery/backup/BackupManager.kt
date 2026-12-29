package com.mygallery.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.data.local.BackupItemEntity
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.toBackupItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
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
        ),
    )

    override val settings: StateFlow<BackupSettings> = mutableSettings.asStateFlow()
    override val backups: Flow<List<BackupItem>> = mediaDao.observeBackups()
        .map { entities -> entities.map { it.toBackupItem() } }

    override suspend fun enqueue(sources: List<BackupSource>) {
        if (!tdlibController.canPostDocuments()) {
            throw SecurityException("Channel document posting permission is required for backup.")
        }
        val now = System.currentTimeMillis()
        for (source in sources.distinctBy { it.uri }) {
            val existing = mediaDao.backupBySourceUri(source.uri)
            if (existing != null && existing.sourceDeletedAt == 0L) continue
            val uri = Uri.parse(source.uri)
            val directPath = uri.path?.takeIf { uri.scheme == "file" && File(it).isFile }
            mediaDao.replaceBackup(
                BackupItemEntity(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    sourceUri = source.uri,
                    sourcePath = directPath,
                    stagedPath = null,
                    fileName = source.displayName.ifBlank { uri.lastPathSegment.orEmpty() },
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        schedule()
    }

    override suspend fun retry(backupId: String) {
        val record = mediaDao.backupById(backupId)
            ?: throw IllegalArgumentException("Backup record not found.")
        if (record.state == BackupState.VERIFIED.name) return
        mediaDao.replaceBackup(
            record.copy(
                state = BackupState.PENDING.name,
                progress = 0,
                errorMessage = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        schedule()
    }

    override fun updateSettings(settings: BackupSettings) {
        preferences.edit()
            .putBoolean(KEY_WIFI_ONLY, settings.wifiOnly)
            .putBoolean(KEY_CHARGING_ONLY, settings.chargingOnly)
            .apply()
        mutableSettings.value = settings
        // Replace queued work so existing records inherit the new constraints. If an upload is
        // cancelled, its sent message ID remains persisted and the replacement verifies it.
        schedule(replace = true)
    }

    /** Called by [LibraryWorker]. Each record fails independently and remains retryable. */
    suspend fun processPending() {
        while (true) {
            val records = mediaDao.pendingBackups(limit = 20)
            if (records.isEmpty()) break
            for (record in records) {
                process(record)
            }
        }
    }

    private suspend fun process(record: BackupItemEntity) {
        var current = record
        try {
            val staged = stageAndHash(current)
            current = staged.first
            val sourceFile = File(
                current.stagedPath ?: current.sourcePath
                    ?: throw IllegalStateException("The selected file is unavailable."),
            )
            if (!sourceFile.isFile || sourceFile.length() <= 0L) {
                throw IllegalStateException("The selected file is unavailable.")
            }

            // A previous attempt may have sent the message before the process stopped. Verify that
            // exact message instead of uploading a duplicate when Retry is pressed.
            if (current.remoteMessageId != 0L) {
                val uploaded = tdlibController.verifyDocument(
                    messageId = current.remoteMessageId,
                    expectedSize = sourceFile.length(),
                )
                markVerified(current, uploaded)
                return
            }

            val hash = staged.second
            val duplicate = mediaDao.backupByHash(hash, current.id)
            if (duplicate != null && duplicate.state != BackupState.FAILED.name) {
                val duplicateStage = current.stagedPath
                current = current.copy(
                    state = BackupState.DUPLICATE.name,
                    progress = 100,
                    errorMessage = "Duplicate of another queued or verified upload: ${duplicate.fileName}",
                    contentHash = hash,
                    stagedPath = null,
                    updatedAt = System.currentTimeMillis(),
                )
                mediaDao.replaceBackup(current)
                duplicateStage?.let { File(it).delete() }
                return
            }

            current = current.copy(
                state = BackupState.UPLOADING.name,
                progress = 5,
                errorMessage = null,
                contentHash = hash,
                updatedAt = System.currentTimeMillis(),
            )
            mediaDao.replaceBackup(current)
            val uploaded = tdlibController.uploadDocument(
                path = sourceFile.absolutePath,
                fileName = current.fileName,
                mimeType = mimeType(current),
                onProgress = { progress ->
                    current = current.copy(progress = progress, updatedAt = System.currentTimeMillis())
                    mediaDao.replaceBackup(current)
                },
                onMessageSent = { messageId ->
                    current = current.copy(
                        remoteMessageId = messageId,
                        updatedAt = System.currentTimeMillis(),
                    )
                    mediaDao.replaceBackup(current)
                },
            )
            markVerified(current, uploaded)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            mediaDao.replaceBackup(
                current.copy(
                    state = BackupState.FAILED.name,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private suspend fun markVerified(current: BackupItemEntity, uploaded: UploadedDocument) {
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
        mediaDao.replaceBackup(updated)
        return updated to hash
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

    override suspend fun freeUpSpace(backupId: String) {
        val record = mediaDao.backupById(backupId)
            ?: throw IllegalArgumentException("Backup record not found.")
        if (record.state != BackupState.VERIFIED.name || record.verifiedAt <= 0L ||
            record.remoteFileId.isBlank() || record.remoteMessageId == 0L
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
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (current.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresCharging(current.chargingOnly)
            .build()
        val request = OneTimeWorkRequestBuilder<LibraryWorker>()
            .setConstraints(constraints)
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
    }
}
