package com.mygallery.core.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class BackupState {
    PENDING,
    UPLOADING,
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
    val remoteFileId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val verifiedAt: Long,
    val sourceDeletedAt: Long,
)

/** App-module backup implementation. Feature code only sees device-source strings and state. */
interface BackupController {
    val backups: Flow<List<BackupItem>>
    val settings: StateFlow<BackupSettings>

    suspend fun enqueue(sources: List<BackupSource>)
    suspend fun retry(backupId: String)
    suspend fun freeUpSpace(backupId: String)
    fun updateSettings(settings: BackupSettings)
}
