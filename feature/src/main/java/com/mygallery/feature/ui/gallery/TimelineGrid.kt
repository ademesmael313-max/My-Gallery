@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)

package com.mygallery.feature.ui.gallery

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.rememberSharedContentState
import androidx.compose.animation.sharedElement
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.animateContentSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.stickyHeader
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.TimelineMetadata
import com.mygallery.core.timeline.TimelineEntry
import com.mygallery.core.timeline.TimelineHeader
import com.mygallery.core.timeline.TimelineHeaderKind
import com.mygallery.core.timeline.TimelineMode
import com.mygallery.core.timeline.TimelineTile
import com.mygallery.core.timeline.buildTimeline
import com.mygallery.core.timeline.timelineModeForZoom
import com.mygallery.core.timeline.timelineTileSizeDp
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.detail.sharedBoundsMotionSpec
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/**
 * A virtualized timeline. Rows, rather than one composable per photo, keep large flings lazy;
 * stickyHeader supplies real month/year headers instead of a simulated overlay.
 */
@Composable
fun TimelineGrid(
    pagingItems: LazyPagingItems<MediaItem>,
    sharedTransitionScope: SharedTransitionScope,
    focusedMediaId: String?,
    focusedItem: MediaItem?,
    viewerSharedVisible: Boolean,
    sharedTransitionPending: Boolean,
    retainFocusedTile: Boolean,
    downloadsEnabled: Boolean,
    animationsEnabled: Boolean,
    onOpenMedia: (MediaItem, List<String>) -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit,
    metadata: List<TimelineMetadata>,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    // Scale 1..3 maps continuously to normalized zoom 0..1. Multiplying the scale, rather
    // than the normalized value, makes the first pinch out of the day layout work correctly.
    var zoomScale by rememberSaveable { mutableStateOf(1f) }
    val zoom = ((zoomScale - 1f) / 2f).coerceIn(0f, 1f)
    val mode = timelineModeForZoom(zoom)
    val loadedItems = pagingItems.itemSnapshotList.items
    val timelineMetadata = metadata.ifEmpty {
        if (pagingItems.itemCount == loadedItems.size) {
            loadedItems.map { TimelineMetadata(it.id, it.messageId, it.takenAt) }
        } else {
            emptyList()
        }
    }
    val loadedById = remember(loadedItems) { loadedItems.associateBy { it.id } }
    // Grouping depends only on metadata. Image/path updates must not rebuild every lazy row.
    val timelineItems = remember(timelineMetadata) {
        timelineMetadata.map { it.toPlaceholderMedia() }
    }
    val timeline = remember(timelineItems, mode) { buildTimeline(timelineItems, mode) }
    // A viewer session follows the tiles in this exact layout. In aggregated modes this avoids
    // returning to a photo that has no representative tile in the grid.
    val viewerSequence = remember(timeline.entries) {
        timeline.entries.mapNotNull { it.tile?.media?.id }.distinct()
    }
    val pagingIndexes = remember(timelineMetadata) {
        timelineMetadata.mapIndexed { index, item -> item.id to index }.toMap()
    }

    var selectionActive by remember { mutableStateOf(false) }
    var selectionAdd by remember { mutableStateOf(true) }
    val selectedIds = remember { mutableStateMapOf<String, Boolean>() }
    val tileBounds = remember { mutableStateMapOf<String, Rect?>() }
    var gridCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var autoScrollJob by remember { mutableStateOf<Job?>(null) }
    var autoScrollDirection by remember { mutableStateOf(0) }
    var scrubScrollJob by remember { mutableStateOf<Job?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubDate by remember { mutableStateOf(0L) }

    fun selectDuringDrag(itemId: String, add: Boolean) {
        if (add) selectedIds[itemId] = true else selectedIds.remove(itemId)
    }

    fun selectAt(position: Offset, add: Boolean) {
        val rootPosition = gridCoordinates?.localToRoot(position) ?: position
        val itemId = tileBounds.entries.firstOrNull { (_, bounds) ->
            bounds?.contains(rootPosition) == true
        }?.key
        if (itemId != null) selectDuringDrag(itemId, add)
    }

    fun updateAutoScroll(position: Offset) {
        val edge = with(density) { 48.dp.toPx() }
        val nearStart = position.y < edge
        val nearEnd = position.y > (gridCoordinates?.size?.height ?: 0f) - edge
        if (!nearStart && !nearEnd) {
            autoScrollJob?.cancel()
            autoScrollJob = null
            autoScrollDirection = 0
            return
        }
        val direction = if (nearStart) -1 else 1
        if (autoScrollJob?.isActive == true && autoScrollDirection == direction) return
        autoScrollJob?.cancel()
        autoScrollDirection = direction
        autoScrollJob = scope.launch {
            while (isActive) {
                listState.scrollBy(if (direction < 0) (-24).dp else 24.dp)
                delay(16)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { gridCoordinates = it },
    ) {
        // LazyColumn has 8dp content padding on both sides and a 36dp scrubber at the end.
        val availableWidth = (maxWidth.value - 52f).coerceAtLeast(1f)
        val tileSizeDp = timelineTileSizeDp(zoom).coerceAtMost(availableWidth)
        val columns = ((availableWidth + 4f) / (tileSizeDp + 4f)).toInt().coerceIn(1, 12)
        val rows = remember(timeline.entries, columns) {
            buildTimelineRows(timeline.entries, columns)
        }
        val visibleIndexes = listState.layoutInfo.visibleItemsInfo.map { it.index }

        // Keep the current viewer photo's tile composed behind the overlay. This is what gives
        // the return shared-element transition a real source even after several photo swipes.
        LaunchedEffect(
            focusedMediaId,
            focusedItem?.isPlaceholder,
            downloadsEnabled,
            rows,
            visibleIndexes,
            retainFocusedTile,
        ) {
            if (!retainFocusedTile) return@LaunchedEffect
            val id = focusedMediaId ?: return@LaunchedEffect
            val rowIndex = rows.indexOfFirst { row -> row.tiles.any { it.media.id == id } }
            if (rowIndex >= 0 && visibleIndexes.none { it == rowIndex }) {
                listState.scrollToItem(rowIndex)
            }
        }

        LaunchedEffect(visibleIndexes, rows, loadedById, downloadsEnabled) {
            if (!downloadsEnabled) return@LaunchedEffect
            val visibleMedia = visibleIndexes.sorted().flatMap { index ->
                rows.getOrNull(index)?.tiles.orEmpty().mapNotNull { tile ->
                    loadedById[tile.media.id]
                }
            }
            onVisibleItemsChanged(visibleMedia)
        }

        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 36.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            var startScale = zoomScale
                            var startSpan = 0f
                            var pinching = false
                            do {
                                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    val first = pressed[0].position
                                    val second = pressed[1].position
                                    val span = sqrt(
                                        (first.x - second.x) * (first.x - second.x) +
                                            (first.y - second.y) * (first.y - second.y),
                                    )
                                    if (!pinching) {
                                        pinching = true
                                        startScale = zoomScale
                                        startSpan = span.coerceAtLeast(1f)
                                    }
                                    if (span > 0f) {
                                        zoomScale = (startScale * (span / startSpan)).coerceIn(1f, 3f)
                                        // Consume only multi-pointer motion; one-finger scrolling
                                        // remains available to LazyColumn.
                                        event.changes.forEach { it.consume() }
                                    }
                                } else {
                                    pinching = false
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(selectionActive, selectionAdd) {
                        if (!selectionActive) return@pointerInput
                        detectDragGestures(
                            onDragStart = { position ->
                                selectAt(position, selectionAdd)
                                updateAutoScroll(position)
                            },
                            onDrag = { change, _ ->
                                selectAt(change.position, selectionAdd)
                                updateAutoScroll(change.position)
                            },
                            onDragEnd = { autoScrollJob?.cancel() },
                            onDragCancel = { autoScrollJob?.cancel() },
                        )
                    },
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rows.forEach { row ->
                    val header = row.header
                    when {
                        header != null && header.kind != TimelineHeaderKind.DAY ->
                            stickyHeader(key = row.key) {
                                TimelineHeaderContent(header)
                            }
                        header != null -> item(key = row.key) {
                            TimelineHeaderContent(header)
                        }
                        else -> item(key = row.key) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(
                                    4.dp,
                                    Alignment.CenterHorizontally,
                                ),
                            ) {
                                row.tiles.forEach { tile ->
                                    val pagingIndex = pagingIndexes[tile.media.id]
                                    val pagedItem = if (pagingIndex != null &&
                                        pagingIndex < pagingItems.itemCount
                                    ) {
                                        // Indexed access is intentional here: it registers the
                                        // visible tile with Paging. Off-screen tiles are not composed.
                                        pagingItems[pagingIndex]
                                    } else {
                                        null
                                    }
                                    val focusedTileItem = focusedItem?.takeIf {
                                        it.id == tile.media.id && !it.isPlaceholder
                                    }
                                    val focusedPlaceholder = focusedItem?.takeIf {
                                        it.id == tile.media.id
                                    }
                                    val item = focusedTileItem
                                        ?: pagedItem
                                        ?: loadedById[tile.media.id]
                                        ?: focusedPlaceholder
                                        ?: tile.media
                                    val tileModifier = Modifier
                                        .width(tileSizeDp.dp)
                                        .height(tileSizeDp.dp)
                                        .animateContentSize()
                                    if (item.isPlaceholder && focusedItem?.id != item.id) {
                                        Box(
                                            modifier = tileModifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Photo,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    } else {
                                        TimelineTileContent(
                                            tile = tile.copy(media = item),
                                            modifier = tileModifier,
                                            sharedElementVisible = item.id != focusedMediaId ||
                                                !viewerSharedVisible,
                                            sharedTransitionPending = sharedTransitionPending,
                                            selected = selectedIds.containsKey(item.id),
                                            selectionActive = selectionActive,
                                            onOpen = { onOpenMedia(item, viewerSequence) },
                                            onLongPress = { media ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val wasSelected = selectedIds.containsKey(media.id)
                                                selectionAdd = !wasSelected
                                                if (wasSelected) selectedIds.remove(media.id)
                                                else selectedIds[media.id] = true
                                                selectionActive = true
                                            },
                                            onToggleSelection = { mediaId ->
                                                if (selectedIds.containsKey(mediaId)) {
                                                    selectedIds.remove(mediaId)
                                                } else {
                                                    selectedIds[mediaId] = true
                                                }
                                            },
                                            onBoundsChanged = { id, bounds ->
                                                if (bounds == null) tileBounds.remove(id)
                                                else tileBounds[id] = bounds
                                            },
                                            sharedTransitionScope = sharedTransitionScope,
                                            animationsEnabled = animationsEnabled,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (selectionActive) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(end = 36.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.selection_selected, selectedIds.size),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            selectedIds.clear()
                            selectionActive = false
                            autoScrollJob?.cancel()
                        },
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.selection_done))
                    }
                }
            }

            TimelineScrubber(
                modifier = Modifier.align(Alignment.CenterEnd),
                date = scrubDate,
                active = scrubbing,
                mode = mode,
                onStarted = { scrubbing = true },
                onScrub = { fraction ->
                    val target = timeline.scrubTarget(fraction)
                    if (target != null) {
                        scrubDate = target.date
                        val targetKey = timeline.entries[target.entryIndex].tile?.key
                        val rowIndex = rows.indexOfFirst { row ->
                            row.tiles.any { it.key == targetKey }
                        }
                        if (rowIndex >= 0) {
                            scrubScrollJob?.cancel()
                            scrubScrollJob = scope.launch { listState.scrollToItem(rowIndex) }
                        }
                    }
                },
                onEnded = {
                    scrubbing = false
                    autoScrollJob?.cancel()
                    scrubScrollJob?.cancel()
                },
            )
        }
    }
}

@Composable
private fun TimelineHeaderContent(header: TimelineHeader) {
    val pattern = when (header.kind) {
        TimelineHeaderKind.MONTH -> "MMMM yyyy"
        TimelineHeaderKind.DAY -> "EEEE, MMM d"
        TimelineHeaderKind.YEAR -> "yyyy"
    }
    Text(
        text = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(header.date)),
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Composable
private fun TimelineTileContent(
    tile: TimelineTile,
    modifier: Modifier,
    sharedElementVisible: Boolean,
    sharedTransitionPending: Boolean,
    selected: Boolean,
    selectionActive: Boolean,
    onOpen: () -> Unit,
    onLongPress: (MediaItem) -> Unit,
    onToggleSelection: (String) -> Unit,
    onBoundsChanged: (String, Rect?) -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animationsEnabled: Boolean,
) {
    val sharedModifier = with(sharedTransitionScope) {
        Modifier.sharedElementWithCallerManagedVisibility(
            rememberSharedContentState(key = "media-${tile.media.id}"),
            visible = sharedElementVisible,
            boundsTransform = { _, _ -> sharedBoundsMotionSpec(animationsEnabled) },
        )
    }
    DisposableEffect(tile.media.id) {
        onDispose { onBoundsChanged(tile.media.id, null) }
    }
    val content: @Composable BoxScope.() -> Unit = {
        MediaImage(
            item = tile.media,
            modifier = Modifier.fillMaxSize(),
            contentDescription = stringResource(R.string.photo_thumbnail),
        )
        if (tile.count > 1) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = tile.count.toString(),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
    val interactionModifier = Modifier
        .clip(RoundedCornerShape(12.dp))
        .border(
            width = if (selected) 3.dp else 0.dp,
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(12.dp),
        )
        .combinedClickable(
            onClick = {
                if (selectionActive) onToggleSelection(tile.media.id) else onOpen()
            },
            onLongClick = { onLongPress(tile.media) },
        )
    val positionedModifier = Modifier.onGloballyPositioned { coordinates ->
        onBoundsChanged(tile.media.id, coordinates.boundsInRoot())
    }
    Box {
        Box(
            modifier = sharedModifier
                .then(modifier)
                .then(if (sharedElementVisible) interactionModifier else Modifier)
                .then(positionedModifier),
        ) {
            if (sharedElementVisible) {
                with(this) { content() }
            }
        }
        // Keep the open viewer's source tile visible behind it when no shared transition is
        // running. During a real transition only the target copy is rendered.
        if (!sharedElementVisible && !sharedTransitionScope.isTransitionActive &&
            !sharedTransitionPending
        ) {
            Box(
                modifier = modifier
                    .then(interactionModifier)
                    .then(positionedModifier),
            ) {
                with(this) { content() }
            }
        }
    }
}

@Composable
private fun TimelineScrubber(
    modifier: Modifier,
    date: Long,
    active: Boolean,
    mode: TimelineMode,
    onStarted: () -> Unit,
    onScrub: (Float) -> Unit,
    onEnded: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var lastTick by remember { mutableStateOf(-1) }
    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(36.dp)
            .pointerInput(Unit) {
                fun report(position: Offset) {
                    val fraction = (position.y / size.height).coerceIn(0f, 1f)
                    onScrub(fraction)
                    val tick = (fraction * 100f).toInt()
                    if (tick != lastTick) {
                        lastTick = tick
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
                detectDragGestures(
                    onDragStart = {
                        onStarted()
                        report(it)
                    },
                    onDrag = { change, _ -> report(change.position) },
                    onDragEnd = onEnded,
                    onDragCancel = onEnded,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .width(2.dp)
                .background(MaterialTheme.colorScheme.outline),
        )
        if (active && date > 0L) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(116.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = SimpleDateFormat(
                        when (mode) {
                            TimelineMode.DAY -> "MMM d, yyyy"
                            TimelineMode.MONTH -> "MMMM yyyy"
                            TimelineMode.YEAR -> "yyyy"
                        },
                        Locale.getDefault(),
                    ).format(Date(date)),
                    modifier = Modifier.padding(8.dp),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private data class TimelineRow(
    val key: String,
    val header: TimelineHeader? = null,
    val tiles: List<TimelineTile> = emptyList(),
)

private fun buildTimelineRows(entries: List<TimelineEntry>, columns: Int): List<TimelineRow> {
    val rows = mutableListOf<TimelineRow>()
    val bufferedTiles = mutableListOf<TimelineTile>()

    fun flushTiles() {
        if (bufferedTiles.isEmpty()) return
        rows += TimelineRow(
            key = "tiles:${bufferedTiles.first().key}:${bufferedTiles.size}",
            tiles = bufferedTiles.toList(),
        )
        bufferedTiles.clear()
    }

    entries.forEach { entry ->
        val tile = entry.tile
        if (tile == null) {
            flushTiles()
            rows += TimelineRow(key = entry.key, header = entry.header)
        } else {
            bufferedTiles += tile
            if (bufferedTiles.size == columns) flushTiles()
        }
    }
    flushTiles()
    return rows
}
