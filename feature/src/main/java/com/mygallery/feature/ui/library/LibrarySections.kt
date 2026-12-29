package com.mygallery.feature.ui.library

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.mygallery.core.backup.BackupItem
import com.mygallery.core.backup.BackupState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.isTrashRecoveryAvailable
import com.mygallery.core.domain.trashExpiresAt
import com.mygallery.feature.ui.detail.EditorDialog
import java.text.DateFormat
import java.util.Date

@Composable
internal fun LibraryContent(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    downloadsEnabled: Boolean = true,
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    var downloadMessage by remember { mutableStateOf<String?>(null) }
    val downloadPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            downloadMessage = null
            viewModel.downloadSelected()
        } else {
            downloadMessage = "Storage permission is required for downloads on this Android version."
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> viewModel.enqueueFolder(uri) }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            Text("Library", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Back up originals, organize collections, recover trash, and protect a locked folder.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            state.message?.let { Message(it) }
            downloadMessage?.let { Message(it) }
        }
        if (state.selectedIds.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${state.selectedIds.size} selected", style = MaterialTheme.typography.titleMedium)
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Button(
                                onClick = { activity?.let(viewModel::shareSelected) },
                                enabled = activity != null,
                            ) { Text("Share") }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                        ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                        ) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        downloadPermissionLauncher.launch(
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                        )
                                    } else {
                                        viewModel.downloadSelected()
                                    }
                                },
                            ) { Text("Download") }
                            TextButton(onClick = viewModel::clearSelection) { Text("Clear") }
                        }
                        Row(modifier = Modifier.fillMaxWidth()) {
                            if (state.selectedIds.size == 1) {
                                val selected = viewModel.selectedItems().singleOrNull()
                                if (selected != null) {
                                    TextButton(onClick = { viewModel.toggleFavorite(selected.id) }) {
                                        Text(if (selected.isFavorite) "Unfavorite" else "Favorite")
                                    }
                                    TextButton(onClick = { viewModel.startEdit(selected) }) { Text("Edit") }
                                    TextButton(onClick = { viewModel.lockItem(selected.id) }) { Text("Lock") }
                                }
                            }
                            TextButton(onClick = viewModel::moveSelectedToTrash) { Text("Trash") }
                        }
                    }
                }
            }
        }
        item { BackupSection(state, viewModel, { folderPicker.launch(null) }) }
        item { SectionTitle("All photos") }
        if (state.items.isEmpty()) {
            item { EmptyText("No visible photos yet.") }
        } else {
            item {
                PhotoStrip(
                    state.items,
                    state.selectedIds,
                    onOpen,
                    viewModel::toggleSelection,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                )
            }
        }
        item { SectionTitle("Favorites") }
        if (state.favorites.isEmpty()) {
            item { EmptyText("No favorites yet.") }
        } else {
            item {
                PhotoStrip(
                    state.favorites,
                    state.selectedIds,
                    onOpen,
                    viewModel::toggleSelection,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                )
            }
        }
        item { TrashSection(state, viewModel) }
        item {
            LockedSection(
                state,
                viewModel,
                onOpen,
                context,
                downloadsEnabled = downloadsEnabled,
            )
        }
    }
    state.editingItem?.let { item ->
        EditorDialog(
            item = item,
            onDismiss = viewModel::closeEditor,
            onSave = viewModel::saveEdit,
            onPrepare = { viewModel.prepareForEdit(item) },
        )
    }
}

@Composable
private fun BackupSection(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    onChooseFolder: () -> Unit,
) {
    SectionTitle("Device backup")
    Text(
        "Original-quality documents preserve the source bytes and EXIF. Wi-Fi/charging constraints and channel posting rights are enforced.",
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    when (state.canPostDocuments) {
        true -> Text("Channel document posting is allowed.", color = MaterialTheme.colorScheme.primary)
        false -> Text("Channel document posting is not allowed. Ask an administrator for posting rights.")
        null -> TextButton(onClick = viewModel::refreshChannelRights) { Text("Check channel posting rights") }
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onChooseFolder, enabled = !state.busy) { Text("Choose device folder") }
        if (state.busy) CircularProgressIndicator(modifier = Modifier.padding(start = 12.dp).size(24.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (state.backupSettings.paused) "Backup queue paused" else "Backup queue active",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = {
                if (state.backupSettings.paused) viewModel.resumeBackup() else viewModel.pauseBackup()
            },
            enabled = !state.busy,
        ) {
            Text(if (state.backupSettings.paused) "Resume" else "Pause")
        }
    }
    if (state.backupSettings.paused) {
        Text(
            "Pause is saved on this device. Resume reconciles interrupted uploads before sending again.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(
            checked = state.backupSettings.wifiOnly,
            onCheckedChange = { viewModel.updateBackupSettings(state.backupSettings.copy(wifiOnly = it)) },
        )
        Text("Wi-Fi only", modifier = Modifier.padding(start = 8.dp))
        Switch(
            checked = state.backupSettings.chargingOnly,
            onCheckedChange = { viewModel.updateBackupSettings(state.backupSettings.copy(chargingOnly = it)) },
            modifier = Modifier.padding(start = 16.dp),
        )
        Text("Charging only", modifier = Modifier.padding(start = 8.dp))
    }
    if (state.backups.isEmpty()) {
        EmptyText("No device backups queued.")
    } else {
        state.backups.forEach { backup -> BackupRow(backup, viewModel) }
    }
    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
}

@Composable
private fun BackupRow(backup: BackupItem, viewModel: LibraryViewModel) {
    var confirmSendAgain by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(backup.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text("${backup.state}  •  ${backup.progress}%", style = MaterialTheme.typography.bodySmall)
            if (backup.state == BackupState.UPLOADING || backup.state == BackupState.PENDING ||
                backup.state == BackupState.RETRY || backup.state == BackupState.RECONCILE
            ) {
                LinearProgressIndicator(
                    progress = { backup.progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
            }
            backup.errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row {
                if (backup.state == BackupState.FAILED || backup.state == BackupState.DUPLICATE ||
                    backup.state == BackupState.RETRY || backup.state == BackupState.RECONCILE
                ) {
                    TextButton(onClick = { viewModel.retryBackup(backup.id) }) {
                        Text(if (backup.state == BackupState.RECONCILE) "Check again" else "Retry")
                    }
                }
                if (backup.state == BackupState.RECONCILE) {
                    TextButton(onClick = { confirmSendAgain = true }) { Text("Send again") }
                }
                if (backup.state == BackupState.VERIFIED && backup.sourceDeletedAt == 0L) {
                    TextButton(onClick = { viewModel.freeUpSpace(backup.id) }) { Text("Free up space") }
                }
                if (backup.sourceDeletedAt > 0L) Text("Original removed after verification", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmSendAgain) {
        AlertDialog(
            onDismissRequest = { confirmSendAgain = false },
            title = { Text("Send another copy?") },
            text = {
                Text(
                    "The earlier upload could not be confirmed. Continue only if you have checked " +
                        "the channel and no matching post is visible. Automatic retries never use this override.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSendAgain = false
                        viewModel.sendAgainBackup(backup.id)
                    },
                ) { Text("Send again") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSendAgain = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TrashSection(state: LibraryUiState, viewModel: LibraryViewModel) {
    SectionTitle("Trash · 30-day recovery")
    Text(
        "Channel deletion is blocked until the full recovery period has elapsed. Restoring keeps the channel item; expired items are cleaned up in the background.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (state.trashedItems.isEmpty()) {
        EmptyText("Trash is empty.")
    } else {
        state.trashedItems.forEach { item ->
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(item.fileName.ifBlank { item.caption.ifBlank { "Photo" } })
                val expires = trashExpiresAt(item.trashedAt)
                val remaining = if (isTrashRecoveryAvailable(item.trashedAt)) {
                    "Recovery until ${DateFormat.getDateTimeInstance().format(Date(expires))}"
                } else {
                    "Recovery period elapsed; permanent deletion is available"
                }
                Text(remaining, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(
                        onClick = { viewModel.restoreFromTrash(item.id) },
                        enabled = isTrashRecoveryAvailable(item.trashedAt),
                    ) { Text("Restore") }
                    TextButton(
                        onClick = { viewModel.deletePermanently(listOf(item.id)) },
                        enabled = !isTrashRecoveryAvailable(item.trashedAt),
                    ) { Text("Delete permanently") }
                }
            }
        }
    }
    }
}

@Composable
private fun LockedSection(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    context: android.content.Context,
    downloadsEnabled: Boolean,
) {
    SectionTitle("Biometric locked folder")
    Text(
        "Locked photos are excluded from search, albums, timeline, and memories. Unlock with a device biometric.",
        style = MaterialTheme.typography.bodySmall,
    )
    var biometricMessage by remember { mutableStateOf<String?>(null) }
    val activity = context.findActivity() as? FragmentActivity
    val callback = remember {
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                biometricMessage = null
                viewModel.unlockFolder()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                biometricMessage = errString.toString()
            }

            override fun onAuthenticationFailed() {
                biometricMessage = "Biometric did not match. Try again."
            }
        }
    }
    val prompt = remember(activity) {
        activity?.let {
            BiometricPrompt(it, ContextCompat.getMainExecutor(context), callback)
        }
    }
    val promptInfo = remember {
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock locked folder")
            .setSubtitle("Authenticate to view protected photos")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
    }
    biometricMessage?.let { Message(it) }
    if (!state.unlocked) {
        Button(
            onClick = {
                val manager = BiometricManager.from(context)
                if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) !=
                    BiometricManager.BIOMETRIC_SUCCESS
                ) {
                    biometricMessage = "Strong biometric authentication is not available on this device."
                } else if (prompt != null) {
                    prompt.authenticate(promptInfo)
                } else {
                    biometricMessage = "Open the app from a FragmentActivity to use biometrics."
                }
            },
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            Icon(Icons.Default.Lock, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Unlock locked folder")
        }
    } else {
        TextButton(onClick = viewModel::lockFolder) { Text("Lock folder again") }
        if (state.lockedItems.isEmpty()) {
            EmptyText("No locked photos.")
        } else {
            val activeLockedItems = state.lockedItems.filter { it.trashedAt == 0L }
            if (activeLockedItems.isNotEmpty()) {
                PhotoStrip(
                    activeLockedItems,
                    state.selectedIds,
                    onOpen,
                    viewModel::toggleSelection,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                )
            }
            state.lockedItems.forEach { item ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            item.fileName.ifBlank { item.caption },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.removeFromLockedFolder(item.id) }) {
                            Text("Remove lock")
                        }
                    }
                    if (item.trashedAt > 0L) {
                        val expires = trashExpiresAt(item.trashedAt)
                        val remaining = if (isTrashRecoveryAvailable(item.trashedAt)) {
                            "In trash; recover until ${DateFormat.getDateTimeInstance().format(Date(expires))}"
                        } else {
                            "Recovery period elapsed"
                        }
                        Text(remaining, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(
                                onClick = { viewModel.restoreFromTrash(item.id) },
                                enabled = isTrashRecoveryAvailable(item.trashedAt),
                            ) {
                                Text("Restore")
                            }
                            TextButton(
                                onClick = { viewModel.deletePermanently(listOf(item.id)) },
                                enabled = !isTrashRecoveryAvailable(item.trashedAt),
                            ) { Text("Delete permanently") }
                        }
                    } else {
                        TextButton(onClick = { viewModel.moveToTrash(item.id) }) { Text("Trash") }
                    }
                }
            }
        }
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> base.findActivity()
    else -> null
}
