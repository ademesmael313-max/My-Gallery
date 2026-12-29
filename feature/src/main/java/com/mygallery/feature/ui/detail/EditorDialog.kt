package com.mygallery.feature.ui.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.PhotoEdit
import com.mygallery.core.domain.PhotoFilter
import com.mygallery.feature.ui.components.MediaImage

/** Non-destructive editor: saving always creates another MediaItem instead of replacing the source. */
@Composable
fun EditorDialog(
    item: MediaItem,
    onDismiss: () -> Unit,
    onSave: (PhotoEdit) -> Unit,
    onPrepare: () -> Unit = {},
) {
    var edit by remember(item.id) { mutableStateOf(PhotoEdit()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit a new copy") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "Crop, rotate, adjust, or filter without changing the original channel photo.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (item.isCompressedPhoto) {
                    Text(
                        "This source is a compressed Telegram photo. Only its posting date exists; it has no EXIF metadata.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                MediaImage(
                    item = item,
                    modifier = Modifier.fillMaxWidth().height(220.dp).padding(vertical = 8.dp),
                )
                if (item.localPath == null) {
                    Text("Download the original before saving an edit.", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onPrepare) { Text("Download original") }
                }
                EditSlider("Crop left", edit.cropLeft, 0f..0.45f) { edit = edit.copy(cropLeft = it) }
                EditSlider("Crop right", edit.cropRight, 0.55f..1f) { edit = edit.copy(cropRight = it) }
                EditSlider("Crop top", edit.cropTop, 0f..0.45f) { edit = edit.copy(cropTop = it) }
                EditSlider("Crop bottom", edit.cropBottom, 0.55f..1f) { edit = edit.copy(cropBottom = it) }
                EditSlider(
                    "Rotation (90° steps)",
                    edit.rotationDegrees,
                    0f..270f,
                    steps = 2,
                ) { edit = edit.copy(rotationDegrees = it) }
                EditSlider("Brightness", edit.brightness, -1f..1f) { edit = edit.copy(brightness = it) }
                EditSlider("Contrast", edit.contrast, 0.5f..1.5f) { edit = edit.copy(contrast = it) }
                EditSlider("Saturation", edit.saturation, 0f..2f) { edit = edit.copy(saturation = it) }
                Text("Filter", style = MaterialTheme.typography.titleSmall)
                LazyRow {
                    items(PhotoFilter.entries) { filter ->
                        FilterChip(
                            selected = edit.filter == filter,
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
                enabled = item.localPath != null,
            ) { Text("Save new copy") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun EditSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text("%.2f".format(value), style = MaterialTheme.typography.bodySmall)
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = range,
        steps = steps,
        modifier = Modifier.fillMaxWidth(),
    )
}
