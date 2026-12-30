package com.mygallery.feature.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.storyDestination
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.MediaImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val STORY_ADVANCE_MS = 4_000L
private const val STORY_MOTION_MS = 6_000
private const val STORY_HOLD_MS = 500L

/** An inline, automatically advancing memory preview. Tapping opens the gesture-enabled viewer. */
@Composable
internal fun MemoryStoryReel(
    items: List<MediaItem>,
    onPlay: (List<MediaItem>, Int) -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit,
    downloadsEnabled: Boolean,
    active: Boolean = true,
    selectedIds: Set<String> = emptySet(),
    onSelectionChanged: ((String) -> Unit)? = null,
) {
    if (items.isEmpty()) return
    var index by rememberSaveable { mutableStateOf(0) }
    var playing by rememberSaveable { mutableStateOf(true) }
    val safeIndex = index.coerceIn(0, items.lastIndex)
    val item = items[safeIndex]
    val memoryPhotoLabel = stringResource(R.string.memory_photo)
    val motion = remember(item.id) { Animatable(0f) }
    val visibleCallback = rememberUpdatedState(onVisibleItemsChanged)

    LaunchedEffect(item.id, active, playing) {
        if (!active || !playing) return@LaunchedEffect
        while (true) {
            motion.animateTo(1f, tween(STORY_MOTION_MS, easing = LinearEasing))
            motion.animateTo(0f, tween(STORY_MOTION_MS, easing = LinearEasing))
        }
    }
    LaunchedEffect(item.id, safeIndex, items.size, active, playing) {
        if (!active || !playing || items.size < 2) return@LaunchedEffect
        delay(STORY_ADVANCE_MS)
        index = storyDestination(safeIndex, 1, items.size)
    }
    LaunchedEffect(active, downloadsEnabled) {
        if (!active || !downloadsEnabled) visibleCallback.value(emptyList())
    }
    LaunchedEffect(item, active, downloadsEnabled) {
        if (active && downloadsEnabled) visibleCallback.value(listOf(item))
    }
    DisposableEffect(Unit) {
        onDispose { visibleCallback.value(emptyList()) }
    }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(12.dp)),
            ) {
                MediaImage(
                    item = item,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onPlay(items, safeIndex) }
                        .graphicsLayer {
                            val progress = motion.value
                            scaleX = 1.10f + 0.10f * progress
                            scaleY = 1.10f + 0.10f * progress
                            translationX = -12f + 24f * progress
                        },
                    contentScale = ContentScale.Crop,
                    contentDescription = item.caption.ifBlank { memoryPhotoLabel },
                    showCloudStatus = true,
                )
                IconButton(
                    onClick = { playing = !playing },
                    modifier = Modifier.align(Alignment.BottomEnd),
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) stringResource(R.string.pause_memories) else stringResource(R.string.play_memories),
                        tint = Color.White,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${safeIndex + 1}/${items.size}  " +
                        item.caption.ifBlank { item.fileName.ifBlank { memoryPhotoLabel } },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                onSelectionChanged?.let { selectionCallback ->
                    TextButton(onClick = { selectionCallback(item.id) }) {
                        Text(if (item.id in selectedIds) "Deselect" else "Select")
                    }
                }
            }
        }
    }
}

/** Full-screen story playback with tap, hold, and downward-swipe gestures. */
@Composable
internal fun MemoryStoryViewer(
    items: List<MediaItem>,
    startIndex: Int,
    onDismiss: () -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit,
    downloadsEnabled: Boolean,
) {
    if (items.isEmpty()) return
    var index by remember(startIndex) { mutableStateOf(startIndex.coerceIn(0, items.lastIndex)) }
    var playing by remember { mutableStateOf(true) }
    val safeIndex = index.coerceIn(0, items.lastIndex)
    val item = items[safeIndex]
    val memoryPhotoLabel = stringResource(R.string.memory_photo)
    val storyIds = items.map { it.id }
    val motion = remember(item.id) { Animatable(0f) }
    val dismiss = remember { Animatable(0f) }
    val density = LocalDensity.current
    val latestPlaying = rememberUpdatedState(playing)
    val latestOnDismiss = rememberUpdatedState(onDismiss)
    val visibleCallback = rememberUpdatedState(onVisibleItemsChanged)
    val scope = rememberCoroutineScope()

    fun move(delta: Int) {
        index = storyDestination(safeIndex, delta, items.size)
    }

    LaunchedEffect(item.id, playing) {
        if (!playing) return@LaunchedEffect
        while (true) {
            motion.animateTo(1f, tween(STORY_MOTION_MS, easing = LinearEasing))
            motion.animateTo(0f, tween(STORY_MOTION_MS, easing = LinearEasing))
        }
    }
    LaunchedEffect(item.id, safeIndex, items.size, playing) {
        if (!playing || items.size < 2) return@LaunchedEffect
        delay(STORY_ADVANCE_MS)
        index = storyDestination(safeIndex, 1, items.size)
    }
    LaunchedEffect(downloadsEnabled) {
        if (!downloadsEnabled) visibleCallback.value(emptyList())
    }
    LaunchedEffect(item, downloadsEnabled) {
        if (downloadsEnabled) visibleCallback.value(listOf(item))
    }

    Dialog(
        onDismissRequest = {
            playing = false
            latestOnDismiss.value()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = dismiss.value * heightPx
                        alpha = (1f - dismiss.value).coerceIn(0f, 1f)
                    }
                    .background(Color.Black),
            ) {
                MediaImage(
                    item = item,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val progress = motion.value
                            scaleX = 1.12f + 0.08f * progress
                            scaleY = 1.12f + 0.08f * progress
                            translationX = -18f + 36f * progress
                        },
                    contentScale = ContentScale.Crop,
                    contentDescription = item.caption.ifBlank { memoryPhotoLabel },
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(storyIds, safeIndex) {
                            val touchSlop = with(density) { 18.dp.toPx() }
                            val closeThreshold = with(density) { 96.dp.toPx() }
                            val viewportWidth = size.width.toFloat().coerceAtLeast(1f)
                            val viewportHeight = size.height.toFloat().coerceAtLeast(1f)
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = true)
                                var moved = false
                                var holdTriggered = false
                                var resumeAfterHold = false
                                var dragX = 0f
                                var dragY = 0f
                                val holdJob = scope.launch {
                                    delay(STORY_HOLD_MS)
                                    if (!moved) {
                                        holdTriggered = true
                                        resumeAfterHold = latestPlaying.value
                                        playing = false
                                    }
                                }
                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: continue
                                        if (change.pressed) {
                                            val delta = change.position - down.position
                                            if (!moved && delta.getDistance() > touchSlop) {
                                                moved = true
                                                holdJob.cancel()
                                            }
                                            if (moved) {
                                                dragX = delta.x
                                                dragY = delta.y
                                                val dismissTarget = (dragY / viewportHeight).coerceIn(0f, 1f)
                                                scope.launch { dismiss.snapTo(dismissTarget) }
                                                change.consume()
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    holdJob.cancel()
                                }
                                when {
                                    holdTriggered && !moved -> {
                                        scope.launch { dismiss.snapTo(0f) }
                                        // Holding pauses while pressed; releasing resumes only if
                                        // playback was active when the hold began.
                                        if (resumeAfterHold) playing = true
                                    }
                                    moved && dragY > closeThreshold &&
                                        abs(dragY) > abs(dragX) -> {
                                        playing = false
                                        scope.launch {
                                            dismiss.animateTo(1f, tween(180))
                                            latestOnDismiss.value()
                                        }
                                    }
                                    moved && abs(dragX) > touchSlop &&
                                        abs(dragX) > abs(dragY) -> {
                                        scope.launch { dismiss.snapTo(0f) }
                                        move(if (dragX < 0f) 1 else -1)
                                    }
                                    moved -> {
                                        scope.launch { dismiss.animateTo(0f, tween(160)) }
                                    }
                                    else -> {
                                        scope.launch { dismiss.snapTo(0f) }
                                        move(if (down.position.x < viewportWidth / 2f) -1 else 1)
                                    }
                                }
                            }
                        },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${safeIndex + 1}/${items.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row {
                        IconButton(onClick = { playing = !playing }) {
                            Icon(
                                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (playing) stringResource(R.string.pause_story) else stringResource(R.string.play_story),
                                tint = Color.White,
                            )
                        }
                        IconButton(onClick = latestOnDismiss.value) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.close_stories),
                                tint = Color.White,
                            )
                        }
                    }
                }
                Text(
                    text = "Tap sides to move • Hold to pause • Swipe down to close",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(20.dp),
                )
            }
        }
    }
}
