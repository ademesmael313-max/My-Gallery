package com.mygallery.feature.ui.library

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.CleanerDecision
import com.mygallery.core.domain.StorageInsights
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.feature.ui.components.MediaImage
import java.text.DateFormat
import java.util.Date

@Composable
internal fun CleanerEntry(state: LibraryUiState, viewModel: LibraryViewModel) {
    SectionTitle("Duplicate & blur cleaner")
    Text(
        "Finds likely duplicates and blurred photos on-device. Review is swipe-based and never deletes without confirmation.",
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    Button(onClick = viewModel::startCleaner, enabled = !state.busy) {
        Text("Analyze visible photos")
    }
}

@Composable
internal fun CleanerReviewScreen(state: LibraryUiState, viewModel: LibraryViewModel) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cleaner review", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = viewModel::closeCleaner) { Text("Close") }
        }
        Text(
            "Swipe right to keep or left to remove. A separate confirmation is required before anything moves to Trash.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        if (state.cleanerGroups.isNotEmpty()) {
            Text("${state.cleanerGroups.size} duplicate group(s)", style = MaterialTheme.typography.labelSmall)
        }
        if (state.cleanerSkippedCount > 0) {
            Text("${state.cleanerSkippedCount} unreadable photo(s) skipped", style = MaterialTheme.typography.labelSmall)
        }
        if (state.busy && state.cleanerCandidates.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.cleanerCandidates.isEmpty()) {
            Text("No review candidates.", modifier = Modifier.padding(vertical = 16.dp))
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(state.cleanerCandidates, key = { it.item.id }) { candidate ->
                    CleanerReviewCard(
                        candidate = candidate,
                        decision = state.cleanerReview.decisions[candidate.item.id] ?: CleanerDecision.PENDING,
                        onDecision = { viewModel.setCleanerDecision(candidate.item.id, it) },
                    )
                }
            }
        }
        val removeCount = state.cleanerReview.removalIds(confirmationGranted = true).size
        Text("$removeCount marked for Trash review", style = MaterialTheme.typography.bodySmall)
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Button(
                onClick = viewModel::requestCleanerConfirmation,
                enabled = removeCount > 0 && !state.busy,
                modifier = Modifier.weight(1f),
            ) { Text("Review removal") }
            TextButton(onClick = viewModel::closeCleaner) { Text("Cancel") }
        }
    }
    if (state.cleanerConfirmationVisible) {
        AlertDialog(
            onDismissRequest = viewModel::cancelCleanerConfirmation,
            title = { Text("Move confirmed photos to Trash?") },
            text = {
                Text(
                    "Only the photos marked Remove will move to Trash with the normal 30-day recovery window. " +
                        "No photo will be permanently deleted by this cleaner.",
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmCleaner) { Text("Move to Trash") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelCleanerConfirmation) { Text("Keep reviewing") }
            },
        )
    }
}

@Composable
private fun CleanerReviewCard(
    candidate: CleanerCandidate,
    decision: CleanerDecision,
    onDecision: (CleanerDecision) -> Unit,
) {
    val item = candidate.item
    var offsetX by remember(item.id) { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val threshold = with(density) { 96.dp.toPx() }
    val maximum = with(density) { 240.dp.toPx() }
    val gesture = Modifier.pointerInput(item.id) {
        detectHorizontalDragGestures(
            onDragEnd = {
                when {
                    offsetX >= threshold -> onDecision(CleanerDecision.KEEP)
                    offsetX <= -threshold -> onDecision(CleanerDecision.REMOVE)
                }
                offsetX = 0f
            },
            onDragCancel = { offsetX = 0f },
        ) { change, dragAmount ->
            offsetX = (offsetX + dragAmount).coerceIn(-maximum, maximum)
            change.consume()
        }
    }
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).then(gesture).offset { IntOffset(offsetX.toInt(), 0) }) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MediaImage(item = item, modifier = Modifier.size(88.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(item.fileName.ifBlank { item.caption.ifBlank { "Photo" } }, maxLines = 2)
                    Text(
                        buildList {
                            if (candidate.duplicate) add("Likely duplicate")
                            if (candidate.blur.likelyBlurred) add("Likely blurred")
                            if (isEmpty()) add("Review candidate")
                        }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        when (decision) {
                            CleanerDecision.KEEP -> "Keep — swipe right"
                            CleanerDecision.REMOVE -> "Remove — confirmed separately"
                            CleanerDecision.PENDING -> "Swipe right: keep · left: remove"
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row {
                TextButton(onClick = { onDecision(CleanerDecision.KEEP) }) { Text("Keep") }
                TextButton(onClick = { onDecision(CleanerDecision.REMOVE) }) { Text("Remove") }
            }
        }
    }
}

@Composable
internal fun PortableSection(state: LibraryUiState, viewModel: LibraryViewModel) {
    var pendingRestore by remember { mutableStateOf<SavedMessagesArchive?>(null) }
    SectionTitle("Portable library · Saved Messages")
    Text(
        "Exports actual image bytes, favorites, native albums, and SharedPreferences custom albums as one compressed archive. " +
            "A fresh phone must download and verify the archive before restore imports it.",
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 6.dp),
    )
    Row(modifier = Modifier.fillMaxWidth()) {
        Button(onClick = viewModel::exportPortable, enabled = !state.busy, modifier = Modifier.weight(1f)) {
            Text("Export library")
        }
        TextButton(onClick = viewModel::refreshPortableArchives, enabled = !state.busy) {
            Text("Check Saved Messages")
        }
    }
    state.portableProgress?.let { progress ->
        LinearProgressIndicator(
            progress = { progress / 100f },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
    }
    state.portableArchives.forEach { archive ->
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("Archive ${archive.reference.archiveId.take(12)}…", style = MaterialTheme.typography.titleSmall)
                Text(
                    "${archive.byteCount} bytes · Saved Messages message ${archive.messageId}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { pendingRestore = archive }, enabled = !state.busy) { Text("Verify & restore") }
            }
        }
    }
    pendingRestore?.let { archive ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restore this portable library?") },
            text = { Text("The archive will be downloaded, SHA-256 and image-verified before any photo is imported.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestore = null
                        viewModel.restorePortable(archive)
                    },
                ) { Text("Verify & restore") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun StorageSection(state: LibraryUiState, viewModel: LibraryViewModel) {
    var limitInput by rememberSaveable { mutableStateOf(state.cacheLimitMegabytes) }
    LaunchedEffect(state.cacheLimitMegabytes) { limitInput = state.cacheLimitMegabytes }
    SectionTitle("Storage insights")
    TextButton(onClick = viewModel::refreshStorage, enabled = !state.busy) { Text("Refresh storage") }
    state.storageInsights?.let { insights ->
        StorageSummary(insights)
        OutlinedTextField(
            value = limitInput,
            onValueChange = { limitInput = it.filter { character -> character.isDigit() } },
            label = { Text("Offline cache limit (MB; blank = unlimited)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        Row {
            Button(
                onClick = { viewModel.setCacheLimit(limitInput.toLongOrNull() ?: 0L) },
                enabled = !state.busy,
            ) { Text("Save limit") }
            TextButton(
                onClick = viewModel::enforceCacheLimit,
                enabled = insights.overLimit && !state.busy,
            ) { Text("Enforce limit") }
        }
        if (insights.overLimit) Text("Offline cache is over the saved limit.", color = MaterialTheme.colorScheme.error)
    } ?: Text("Storage details have not been loaded.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun StorageSummary(insights: StorageInsights) {
    Text("Library bytes: ${formatBytes(insights.totalBytes)}", style = MaterialTheme.typography.bodySmall)
    Text("Offline cache: ${formatBytes(insights.offlineCacheBytes)}", style = MaterialTheme.typography.bodySmall)
    if (insights.years.isNotEmpty()) {
        Text(
            "By year: " + insights.years.joinToString { "${it.year} (${it.count}, ${formatBytes(it.bytes)})" },
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (insights.types.isNotEmpty()) {
        Text(
            "By type: " + insights.types.joinToString { "${it.kind.name} (${it.count}, ${formatBytes(it.bytes)})" },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun CapsuleSection(state: LibraryUiState, viewModel: LibraryViewModel) {
    val capsules = state.capsuleItems.filter { !it.isLocked || state.unlocked }
    if (capsules.isEmpty()) return
    SectionTitle("Time capsules")
    Text("These photos are hidden until their selected future date.", style = MaterialTheme.typography.bodySmall)
    capsules.forEach { item ->
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.fileName.ifBlank { item.caption.ifBlank { "Photo" } }, maxLines = 1)
                Text(
                    "Hidden until ${DateFormat.getDateTimeInstance().format(Date(item.capsuleUntil))}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = { viewModel.clearTimeCapsule(item.id) }) { Text("Remove capsule") }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
