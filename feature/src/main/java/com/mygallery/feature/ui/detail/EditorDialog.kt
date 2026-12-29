package com.mygallery.feature.ui.detail

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.feature.R
import com.mygallery.core.domain.PhotoEdit
import com.mygallery.core.domain.PhotoFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Non-destructive editor: preview is in memory and saving always creates another MediaItem. */
@Composable
fun EditorDialog(
    item: MediaItem,
    onDismiss: () -> Unit,
    onSave: (PhotoEdit) -> Unit,
    onPrepare: () -> Unit = {},
    saving: Boolean = false,
) {
    val context = LocalContext.current
    val editingEnabled = item.localPath != null
    // PhotoEditor is stateless apart from its application context; sharing the renderer keeps
    // preview and Save transformations identical without writing a preview file.
    val editor = remember(context) { PhotoEditor(context.applicationContext) }
    var edit by remember(item.id) { mutableStateOf(PhotoEdit()) }
    var preview by remember(item.id, item.localPath) { mutableStateOf<Bitmap?>(null) }
    var previewPending by remember(item.id, item.localPath) {
        mutableStateOf(item.localPath != null)
    }
    var previewError by remember(item.id, item.localPath) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.id, item.localPath, edit, editor) {
        preview = null
        previewError = null
        if (item.localPath == null) {
            previewPending = false
            return@LaunchedEffect
        }
        previewPending = true
        var candidate: Bitmap? = null
        try {
            // Coalesce slider updates while keeping the preview responsive.
            delay(100)
            candidate = editor.renderPreview(item, edit)
            preview = candidate
            candidate = null // The preview state now owns the bitmap.
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            previewError = UserErrorMessage.from(error, "The edited preview could not be rendered.")
        } finally {
            candidate?.let { if (!it.isRecycled) it.recycle() }
            previewPending = false
        }
    }
    DisposableEffect(preview) {
        val bitmap = preview
        onDispose {
            if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit a new copy") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "Crop, rotate, adjust, or filter without changing the original channel photo. " +
                        "The preview is not saved until you choose Save new copy.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (item.isCompressedPhoto) {
                    Text(
                        "This source is a compressed cloud photo. Only its posting date exists; " +
                            "it has no EXIF metadata. The date below is the posting date, not a capture date.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Text(
                        photoDateLabel(item),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .padding(vertical = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        item.localPath == null -> Text(
                            "Download the original to preview edits",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        preview != null -> Image(
                            bitmap = preview!!.asImageBitmap(),
                            contentDescription = stringResource(R.string.edited_photo_preview),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        previewPending -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator()
                            Text(
                                "Rendering edited preview…",
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        else -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "Edited preview unavailable",
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            previewError?.let {
                                Text(
                                    it,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }
                if (item.localPath == null) {
                    Text("Download the original before saving an edit.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onPrepare, enabled = !saving) {
                        Text(stringResource(R.string.download_original))
                    }
                }
                EditSlider("Crop left", edit.cropLeft, 0f..0.45f, enabled = editingEnabled) {
                    edit = edit.copy(cropLeft = it)
                }
                EditSlider("Crop right", edit.cropRight, 0.55f..1f, enabled = editingEnabled) {
                    edit = edit.copy(cropRight = it)
                }
                EditSlider("Crop top", edit.cropTop, 0f..0.45f, enabled = editingEnabled) {
                    edit = edit.copy(cropTop = it)
                }
                EditSlider("Crop bottom", edit.cropBottom, 0.55f..1f, enabled = editingEnabled) {
                    edit = edit.copy(cropBottom = it)
                }
                EditSlider(
                    "Rotation (90° steps)",
                    edit.rotationDegrees,
                    0f..270f,
                    steps = 2,
                    enabled = editingEnabled,
                ) { edit = edit.copy(rotationDegrees = it) }
                EditSlider("Brightness", edit.brightness, -1f..1f, enabled = editingEnabled) {
                    edit = edit.copy(brightness = it)
                }
                EditSlider("Contrast", edit.contrast, 0.5f..1.5f, enabled = editingEnabled) {
                    edit = edit.copy(contrast = it)
                }
                EditSlider("Saturation", edit.saturation, 0f..2f, enabled = editingEnabled) {
                    edit = edit.copy(saturation = it)
                }
                Text("Filter", style = MaterialTheme.typography.titleSmall)
                LazyRow {
                    items(PhotoFilter.entries) { filter ->
                        FilterChip(
                            selected = edit.filter == filter,
                            enabled = editingEnabled,
                            onClick = { edit = edit.copy(filter = filter) },
                            label = { Text(filter.name.lowercase()) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(edit) },
                enabled = editingEnabled && !saving,
            ) { Text(if (saving) "Saving new copy…" else "Save new copy") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        },
    )
}

@Composable
private fun EditSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text("%.2f".format(value), style = MaterialTheme.typography.bodySmall)
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = range,
        steps = steps,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    )
}
