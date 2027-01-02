package com.mygallery.feature.ui.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.formatVideoDuration
import com.mygallery.feature.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun InfoSheet(
    item: MediaItem?,
    visible: Boolean,
    animationsEnabled: Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 0 is fully open and 1 is fully hidden. The same value drives drag, scrim, and exit.
    val progress = remember { Animatable(1f) }
    var sheetHeight by remember { mutableFloatStateOf(0f) }
    var animationJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(visible, animationsEnabled) {
        animationJob?.cancel()
        animationJob = scope.launch {
            progress.animateTo(
                targetValue = if (visible) 0f else 1f,
                animationSpec = floatMotionSpec(animationsEnabled),
            )
        }
    }

    if (!visible && progress.value >= 1f) return

    fun animateTo(target: Float, after: (() -> Unit)? = null) {
        animationJob?.cancel()
        animationJob = scope.launch {
            progress.animateTo(
                targetValue = target,
                animationSpec = floatMotionSpec(animationsEnabled),
            )
            currentCoroutineContext().ensureActive()
            after?.invoke()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f * progress.value))
                .clickable(enabled = visible, onClick = onDismiss),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .wrapContentHeight()
                .onGloballyPositioned { sheetHeight = it.size.height.toFloat() }
                .offset { IntOffset(0, (progress.value * sheetHeight).roundToInt()) }
                .alpha((1f - progress.value).coerceIn(0f, 1f))
                .pointerInput(visible, sheetHeight, animationsEnabled) {
                    if (!visible) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = { animationJob?.cancel() },
                        onVerticalDrag = { change, dragAmount ->
                            val delta = dragAmount / sheetHeight.coerceAtLeast(1f)
                            val target = (progress.value + delta).coerceIn(0f, 1f)
                            scope.launch { progress.snapTo(target) }
                            change.consume()
                        },
                        onDragEnd = {
                            if (progress.value > 0.25f) {
                                // Keep visible=true until the exit finishes so a reverse drag can
                                // interrupt this animation and reopen from the current position.
                                animateTo(1f, onDismiss)
                            } else {
                                animateTo(0f)
                            }
                        },
                        onDragCancel = { animateTo(if (visible) 0f else 1f) },
                    )
                },
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (item?.kind == MediaKind.VIDEO) {
                            stringResource(R.string.info_video_title)
                        } else {
                            stringResource(R.string.info_title)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.info_close),
                        )
                    }
                }
                if (item == null) {
                    Text(stringResource(R.string.detail_not_found_message))
                } else {
                    if (item.isCompressedPhoto) {
                        Text(
                            text = "Compressed cloud photo: only the posting date exists. " +
                                "The cloud provider did not provide EXIF metadata for this post.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                    Text(
                        text = photoDateLabel(item),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                    InfoRow(
                        label = stringResource(R.string.info_size),
                        value = formatBytes(item.byteCount),
                    )
                    InfoRow(
                        label = stringResource(R.string.info_resolution),
                        value = stringResource(
                            R.string.info_resolution_value,
                            item.width,
                            item.height,
                        ),
                    )
                    if (item.kind == MediaKind.VIDEO) {
                        InfoRow(
                            label = stringResource(R.string.info_duration),
                            value = formatVideoDuration(item.duration),
                        )
                    }
                    if (item.caption.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.info_caption),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        Text(
                            text = item.caption,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (item.isCompressedPhoto) {
                        Text(
                            text = stringResource(R.string.info_exif),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        Text(
                            text = "EXIF is not available for this compressed photo post.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    } else if (item.kind != MediaKind.VIDEO) {
                        ExifRows(item = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExifRows(item: MediaItem) {
    var exif by remember(item.id, item.localPath) { mutableStateOf<ExifMetadata?>(null) }
    var loaded by remember(item.id, item.localPath) { mutableStateOf(false) }
    LaunchedEffect(item.id, item.localPath) {
        loaded = false
        exif = null
        exif = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            readExifMetadata(item.localPath)
        }
        loaded = true
    }
    if (!loaded) return
    Text(
        text = stringResource(R.string.info_exif),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp),
    )
    val metadata = exif
    if (metadata == null) {
        Text(
            text = stringResource(R.string.info_no_exif),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        return
    }
    val rows = listOfNotNull(
        metadata.camera?.let { stringResource(R.string.info_camera) to it },
        metadata.lens?.let { stringResource(R.string.info_lens) to it },
        metadata.exposure?.let { stringResource(R.string.info_exposure) to it },
        metadata.aperture?.let { stringResource(R.string.info_aperture) to it },
        metadata.iso?.let { stringResource(R.string.info_iso) to it.toString() },
        metadata.focalLength?.let { stringResource(R.string.info_focal_length) to it },
        metadata.dateTime?.let { stringResource(R.string.info_exif_date) to it },
    )
    rows.forEach { (label, value) -> InfoRow(label = label, value = value) }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/**
 * Telegram's message.date is the posting time for both messagePhoto and messageDocument items.
 * It is not an EXIF capture time. Compressed photos have no EXIF section; original documents can
 * show their separately parsed capture metadata below.
 */
internal fun photoDateLabel(item: MediaItem): String {
    val formatted = DateFormat.getDateTimeInstance().format(Date(item.takenAt))
    return "Posted $formatted"
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit += 1
    }
    return "%.1f %s".format(value, units[unit])
}
