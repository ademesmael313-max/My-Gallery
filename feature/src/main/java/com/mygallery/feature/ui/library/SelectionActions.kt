package com.mygallery.feature.ui.library

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.util.Calendar

/** Shared multi-select actions for the data-driven library destinations. */
@Composable
internal fun LibrarySelectionActions(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    modifier: Modifier = Modifier,
    organizationActions: Boolean = false,
) {
    val context = LocalContext.current
    val activity = context.findSelectionActivity()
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
    val selected = viewModel.selectedItems()
    val actionsEnabled = selected.isNotEmpty() && !state.busy

    Card(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "${state.selectedIds.size} selected",
                style = MaterialTheme.typography.titleMedium,
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = { activity?.let(viewModel::shareSelected) },
                    enabled = activity != null && actionsEnabled,
                ) { Text("Share") }
                TextButton(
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
                    enabled = actionsEnabled,
                ) { Text("Download") }
                TextButton(onClick = viewModel::clearSelection) { Text("Clear") }
            }
            if (organizationActions) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    if (selected.size == 1) {
                        val item = selected.single()
                        TextButton(onClick = { viewModel.toggleFavorite(item.id) }) {
                            Text(if (item.isFavorite) "Unfavorite" else "Favorite")
                        }
                        TextButton(onClick = { viewModel.startEdit(item) }) { Text("Edit") }
                        TextButton(onClick = { viewModel.lockItem(item.id) }) { Text("Lock") }
                        TextButton(
                            onClick = {
                                activity?.let { host ->
                                    val initial = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
                                    DatePickerDialog(
                                        host,
                                        { _, year, month, day ->
                                            val hideUntil = Calendar.getInstance().apply {
                                                set(year, month, day, 23, 59, 59)
                                                set(Calendar.MILLISECOND, 999)
                                            }.timeInMillis
                                            viewModel.setTimeCapsule(item.id, hideUntil)
                                        },
                                        initial.get(Calendar.YEAR),
                                        initial.get(Calendar.MONTH),
                                        initial.get(Calendar.DAY_OF_MONTH),
                                    ).show()
                                }
                            },
                        ) { Text("Time capsule") }
                    }
                    TextButton(
                        onClick = viewModel::moveSelectedToTrash,
                        enabled = actionsEnabled,
                    ) { Text("Trash") }
                }
            }
            downloadMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private tailrec fun Context.findSelectionActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSelectionActivity()
    else -> null
}
