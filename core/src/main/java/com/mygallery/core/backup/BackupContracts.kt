package com.mygallery.core.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class BackupState {
    PENDING,
    UPLOADING,
    /** A known retry is safe because no send attempt was started. */
    RETRY,
    /** An attempt may have reached TDLib; only reconcile it, never blindly send again. */
    RECONCILE,
    VERIFIED,
    FAILED,
    DUPLICATE,
}

data class BackupSource(
    val uri: String,
    val displayName: String,
)

data class BackupSettings(
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = false,
    val paused: Boolean = false,
)

data class BackupItem(
    val id: String,
    val sourceUri: String,
    val sourcePath: String?,
    val stagedPath: String?,
    val fileName: String,
    val contentHash: String,
    val state: BackupState,
    val progress: Int,
    val errorMessage: String?,
    val remoteMessageId: Long,
    val remoteUniqueId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val verifiedAt: Long,
    val sourceDeletedAt: Long,
    val idempotencyToken: String = "",
    val remoteFileId: String = "",
)

/** App-module backup implementation. Feature code only sees device-source strings and state. */
interface BackupController {
    val backups: Flow<List<BackupItem>>
    val settings: StateFlow<BackupSettings>

    suspend fun enqueue(sources: List<BackupSource>)
    suspend fun retry(backupId: String)
    /** Explicit user override after confirming that no matching channel post is visible. */
    suspend fun sendAgain(backupId: String)
    /** Deletes a verified local original only after explicit user confirmation. */
    suspend fun freeUpSpace(backupId: String, confirmationGranted: Boolean = false)
    suspend fun pause()
    suspend fun resume()
    fun updateSettings(settings: BackupSettings)
}
