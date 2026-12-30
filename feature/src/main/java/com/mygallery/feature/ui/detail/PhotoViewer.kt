@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalFoundationApi::class)

package com.mygallery.feature.ui.detail

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.viewer.clamp01
import com.mygallery.core.viewer.clampViewerZoom
import com.mygallery.core.viewer.dismissScale
import com.mygallery.core.viewer.fitViewerSize
import com.mygallery.core.viewer.pagerDirection
import com.mygallery.core.viewer.panFlingTarget
import com.mygallery.core.viewer.resistPagerOffset
import com.mygallery.core.viewer.resistPan
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.LoadingMessage
import com.mygallery.feature.ui.components.MediaImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ViewerGestureMode {
    NONE,
    PAGER,
    DISMISS,
    INFO,
    PAN,
    PINCH,
}

@Composable
fun PhotoViewer(
    mediaId: String,
    stateItem: MediaItem?,
    items: List<MediaItem>,
    previousId: String?,
    nextId: String?,
    sharedTransitionScope: SharedTransitionScope,
    dismissState: ViewerDismissState,
    animationsEnabled: Boolean,
    sharedElementEnabled: Boolean = true,
    sharedElementVisible: Boolean = true,
    interactive: Boolean = true,
    onSelectMedia: (MediaItem) -> Unit,
    onDismiss: (Boolean) -> Unit,
    onShowInfo: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    fun launchContent(block: suspend CoroutineScope.() -> Unit) {
        dismissState.trackContentJob(scope.launch(block = block))
    }

    val pagerOffset = remember { Animatable(0f) }
    val zoom = remember { Animatable(1f) }
    val panX = remember { Animatable(0f) }
    val panY = remember { Animatable(0f) }
    val infoOffset = remember { Animatable(0f) }
    var displayedId by remember { mutableStateOf<String?>(mediaId) }

    val availableItems = items.toMutableList()
    if (stateItem != null) {
        val existingIndex = availableItems.indexOfFirst { it.id == stateItem.id }
        if (existingIndex >= 0) {
            if (availableItems[existingIndex].isPlaceholder && !stateItem.isPlaceholder) {
                availableItems[existingIndex] = stateItem
            }
        } else {
            val insertionIndex = nextId?.let { id -> availableItems.indexOfFirst { it.id == id } }
                ?.takeIf { it >= 0 }
                ?: previousId?.let { id -> availableItems.indexOfFirst { it.id == id } + 1 }
                ?.takeIf { it > 0 }
                ?: availableItems.size
            availableItems.add(insertionIndex.coerceIn(0, availableItems.size), stateItem)
        }
    }
    val displayedItem = availableItems.firstOrNull { it.id == displayedId }
    val displayedIndex = availableItems.indexOfFirst { it.id == displayedId }
    val previousItem = when {
        displayedIndex > 0 -> availableItems[displayedIndex - 1]
        displayedId == stateItem?.id && previousId != null ->
            availableItems.firstOrNull { it.id == previousId }
        else -> null
    }
    val nextItem = when {
        displayedIndex >= 0 && displayedIndex < availableItems.lastIndex ->
            availableItems[displayedIndex + 1]
        displayedId == stateItem?.id && nextId != null ->
            availableItems.firstOrNull { it.id == nextId }
        else -> null
    }
    // Pointer handlers can outlive a Room update. Read the latest neighbors without restarting
    // an active drag just because a placeholder became a full entity.
    val latestPreviousItem by rememberUpdatedState(previousItem)
    val latestNextItem by rememberUpdatedState(nextItem)

    LaunchedEffect(mediaId) {
        dismissState.cancelAnimation()
        displayedId = mediaId
        pagerOffset.snapTo(0f)
    }
    LaunchedEffect(displayedId) {
        panX.snapTo(0f)
        panY.snapTo(0f)
        zoom.snapTo(1f)
        infoOffset.snapTo(0f)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clip(RectangleShape),
    ) {
        val viewportWidth = with(density) { maxWidth.toPx() }
        val viewportHeight = with(density) { maxHeight.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(
                    displayedId,
                    previousItem?.id,
                    nextItem?.id,
                    viewportWidth,
                    viewportHeight,
                    dismissState,
                    animationsEnabled,
                    interactive,
                ) {
                    if (!interactive) return@pointerInput
                    val touchSlop = with(density) { 18.dp.toPx() }
                    var lastTapTime = 0L
                    var lastTapPosition = Offset.Zero

                    fun settlePager(velocityX: Float) {
                        var direction = pagerDirection(
                            offset = pagerOffset.value,
                            width = viewportWidth,
                            velocityX = velocityX,
                            canPrevious = latestPreviousItem != null,
                            canNext = latestNextItem != null,
                        )
                        if (direction == 1 && latestNextItem == null) direction = 0
                        if (direction == -1 && latestPreviousItem == null) direction = 0
                        val targetOffset = when (direction) {
                            1 -> -viewportWidth
                            -1 -> viewportWidth
                            else -> 0f
                        }
                        launchContent {
                            pagerOffset.animateTo(
                                targetValue = targetOffset,
                                animationSpec = floatMotionSpec(animationsEnabled),
                                initialVelocity = velocityX,
                            )
                            currentCoroutineContext().ensureActive()
                            if (direction != 0) {
                                val target = if (direction == 1) latestNextItem else latestPreviousItem
                                if (target != null) {
                                    displayedId = target.id
                                    pagerOffset.snapTo(0f)
                                    currentCoroutineContext().ensureActive()
                                    onSelectMedia(target)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                } else {
                                    pagerOffset.snapTo(0f)
                                }
                            }
                        }
                    }

                    fun settleDismiss(velocityY: Float) {
                        val shouldDismiss = dismissState.progress.value > 0.28f || velocityY > 1_200f
                        dismissState.animationJob?.cancel()
                        dismissState.animationJob = scope.launch {
                            dismissState.progress.animateTo(
                                targetValue = if (shouldDismiss) 1f else 0f,
                                animationSpec = floatMotionSpec(animationsEnabled),
                                initialVelocity = velocityY,
                            )
                            currentCoroutineContext().ensureActive()
                            if (shouldDismiss) onDismiss(false)
                        }
                    }

                    fun settleInfo(velocityY: Float) {
                        val shouldOpen = infoOffset.value < -48.dp.toPx() || velocityY < -900f
                        launchContent {
                            infoOffset.animateTo(
                                targetValue = 0f,
                                animationSpec = floatMotionSpec(animationsEnabled),
                                initialVelocity = velocityY,
                            )
                            currentCoroutineContext().ensureActive()
                            if (shouldOpen) onShowInfo()
                        }
                    }

                    fun settlePan(velocity: Velocity) {
                        val currentZoom = zoom.value
                        val limitX = viewportWidth * (currentZoom - 1f) * 0.5f
                        val limitY = viewportHeight * (currentZoom - 1f) * 0.5f
                        val targetX = panFlingTarget(panX.value, velocity.x, limitX)
                        val targetY = panFlingTarget(panY.value, velocity.y, limitY)
                        launchContent {
                            coroutineScope {
                                launch {
                                    panX.animateTo(
                                        targetValue = targetX,
                                        animationSpec = floatMotionSpec(animationsEnabled),
                                        initialVelocity = velocity.x,
                                    )
                                }
                                launch {
                                    panY.animateTo(
                                        targetValue = targetY,
                                        animationSpec = floatMotionSpec(animationsEnabled),
                                        initialVelocity = velocity.y,
                                    )
                                }
                            }
                        }
                    }

                    fun toggleZoom(focus: Offset) {
                        dismissState.cancelContentAnimations()
                        val oldZoom = zoom.value
                        val targetZoom = if (oldZoom > 1.05f) 1f else 2.5f
                        val center = Offset(viewportWidth / 2f, viewportHeight / 2f)
                        val focal = focus - center
                        val ratio = targetZoom / oldZoom.coerceAtLeast(0.01f)
                        val targetPanX = if (targetZoom == 1f) {
                            0f
                        } else {
                            focal.x - (focal.x - panX.value) * ratio
                        }
                        val targetPanY = if (targetZoom == 1f) {
                            0f
                        } else {
                            focal.y - (focal.y - panY.value) * ratio
                        }
                        launchContent {
                            coroutineScope {
                                launch {
                                    zoom.animateTo(
                                        targetValue = targetZoom,
                                        animationSpec = floatMotionSpec(animationsEnabled),
                                    )
                                }
                                launch {
                                    panX.animateTo(
                                        targetValue = targetPanX,
                                        animationSpec = floatMotionSpec(animationsEnabled),
                                    )
                                }
                                launch {
                                    panY.animateTo(
                                        targetValue = targetPanY,
                                        animationSpec = floatMotionSpec(animationsEnabled),
                                    )
                                }
                            }
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }

                    awaitEachGesture {
                        // A tap must not cancel an in-flight settle. A real drag/pinch cancels
                        // motion below and rebases its coordinates at the interruption.
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragStart = down.position
                        var dragStartPager = pagerOffset.value
                        var dragStartPanX = panX.value
                        var dragStartPanY = panY.value
                        var dragStartDismiss = dismissState.progress.value
                        var dragStartInfo = infoOffset.value
                        var contentCancelled = false

                        fun cancelMotionForDrag() {
                            if (!contentCancelled) {
                                dismissState.cancelAnimation()
                                contentCancelled = true
                            }
                        }

                        var mode = ViewerGestureMode.NONE
                        var moved = false
                        var pinching = false
                        var didPinch = false
                        var pinchStartSpan = 1f
                        var pinchStartCenter = Offset.Zero
                        var pinchStartZoom = zoom.value
                        var pinchStartPanX = dragStartPanX
                        var pinchStartPanY = dragStartPanY
                        var dismissTicked = false
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var lastEvent = down

                        do {
                            val event = awaitPointerEvent()
                            lastEvent = event.changes.firstOrNull() ?: lastEvent
                            event.changes.forEach { change ->
                                if (change.pressed) {
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                }
                            }
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val first = pressed[0].position
                                val second = pressed[1].position
                                val span = kotlin.math.sqrt(
                                    (first.x - second.x) * (first.x - second.x) +
                                        (first.y - second.y) * (first.y - second.y),
                                )
                                val center = Offset(
                                    (first.x + second.x) / 2f,
                                    (first.y + second.y) / 2f,
                                )
                                if (!pinching) {
                                    cancelMotionForDrag()
                                    pinching = true
                                    didPinch = true
                                    lastTapTime = 0L
                                    mode = ViewerGestureMode.PINCH
                                    pinchStartSpan = span.coerceAtLeast(1f)
                                    pinchStartCenter = center
                                    pinchStartZoom = zoom.value
                                    pinchStartPanX = panX.value
                                    pinchStartPanY = panY.value
                                }
                                val nextZoom = clampViewerZoom(pinchStartZoom * span / pinchStartSpan)
                                val limitX = viewportWidth * (nextZoom - 1f) * 0.5f
                                val limitY = viewportHeight * (nextZoom - 1f) * 0.5f
                                val targetPanX = resistPan(
                                    pinchStartPanX + center.x - pinchStartCenter.x,
                                    limitX,
                                )
                                val targetPanY = resistPan(
                                    pinchStartPanY + center.y - pinchStartCenter.y,
                                    limitY,
                                )
                                launchContent {
                                    zoom.snapTo(nextZoom)
                                    panX.snapTo(targetPanX)
                                    panY.snapTo(targetPanY)
                                }
                                moved = true
                                event.changes.forEach { if (it.pressed) it.consume() }
                            } else {
                                if (pinching) {
                                    pinching = false
                                    mode = if (zoom.value > 1.01f) {
                                        ViewerGestureMode.PAN
                                    } else {
                                        ViewerGestureMode.NONE
                                    }
                                    moved = zoom.value > 1.01f
                                    dragStart = pressed.firstOrNull()?.position ?: down.position
                                    dragStartPanX = panX.value
                                    dragStartPanY = panY.value
                                    dragStartPager = pagerOffset.value
                                    dragStartDismiss = dismissState.progress.value
                                    dragStartInfo = infoOffset.value
                                }
                                val change = pressed.firstOrNull()
                                if (change != null) {
                                    if (!moved && mode == ViewerGestureMode.NONE) {
                                        val slopDelta = change.position - dragStart
                                        if (slopDelta.getDistance() >= touchSlop) {
                                            val nextMode = when {
                                                zoom.value > 1.01f -> ViewerGestureMode.PAN
                                                abs(slopDelta.x) > abs(slopDelta.y) -> ViewerGestureMode.PAGER
                                                slopDelta.y > 0f -> ViewerGestureMode.DISMISS
                                                else -> ViewerGestureMode.INFO
                                            }
                                            cancelMotionForDrag()
                                            dragStart = change.position
                                            dragStartPager = pagerOffset.value
                                            dragStartPanX = panX.value
                                            dragStartPanY = panY.value
                                            dragStartDismiss = dismissState.progress.value
                                            dragStartInfo = infoOffset.value
                                            moved = true
                                            mode = nextMode
                                        }
                                    }
                                    val delta = change.position - dragStart
                                    when (mode) {
                                        ViewerGestureMode.PAGER -> {
                                            val targetOffset = resistPagerOffset(
                                                offset = dragStartPager + delta.x,
                                                width = viewportWidth,
                                                canPrevious = latestPreviousItem != null,
                                                canNext = latestNextItem != null,
                                            )
                                            launchContent { pagerOffset.snapTo(targetOffset) }
                                            change.consume()
                                        }
                                        ViewerGestureMode.DISMISS -> {
                                            val progress = clamp01(
                                                dragStartDismiss +
                                                    delta.y / viewportHeight.coerceAtLeast(1f),
                                            )
                                            launchContent {
                                                dismissState.progress.snapTo(progress)
                                            }
                                            if (progress > 0.15f && !dismissTicked) {
                                                dismissTicked = true
                                                haptic.performHapticFeedback(
                                                    HapticFeedbackType.TextHandleMove,
                                                )
                                            }
                                            change.consume()
                                        }
                                        ViewerGestureMode.INFO -> {
                                            val targetInfoOffset = (dragStartInfo + delta.y).coerceIn(
                                                -viewportHeight * 0.35f,
                                                0f,
                                            )
                                            launchContent { infoOffset.snapTo(targetInfoOffset) }
                                            change.consume()
                                        }
                                        ViewerGestureMode.PAN -> {
                                            val currentZoom = zoom.value
                                            val limitX = viewportWidth * (currentZoom - 1f) * 0.5f
                                            val limitY = viewportHeight * (currentZoom - 1f) * 0.5f
                                            val targetPanX = resistPan(dragStartPanX + delta.x, limitX)
                                            val targetPanY = resistPan(dragStartPanY + delta.y, limitY)
                                            launchContent {
                                                panX.snapTo(targetPanX)
                                                panY.snapTo(targetPanY)
                                            }
                                            change.consume()
                                        }
                                        ViewerGestureMode.NONE, ViewerGestureMode.PINCH -> Unit
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        val velocity = tracker.calculateVelocity()
                        when (mode) {
                            ViewerGestureMode.PAGER -> settlePager(velocity.x)
                            ViewerGestureMode.DISMISS -> settleDismiss(velocity.y)
                            ViewerGestureMode.INFO -> settleInfo(velocity.y)
                            ViewerGestureMode.PAN -> settlePan(velocity)
                            ViewerGestureMode.NONE -> {
                                val up = lastEvent
                                val isTap = !moved && !pinching && !didPinch &&
                                    (up.uptimeMillis - down.uptimeMillis) < 350L &&
                                    (up.position - down.position).getDistance() < touchSlop
                                if (isTap) {
                                    if (pagerOffset.value == 0f &&
                                        dismissState.progress.value == 0f &&
                                        lastTapTime != 0L &&
                                        up.uptimeMillis - lastTapTime < 320L &&
                                        (up.position - lastTapPosition).getDistance() < touchSlop
                                    ) {
                                        lastTapTime = 0L
                                        toggleZoom(up.position)
                                    } else {
                                        lastTapTime = up.uptimeMillis
                                        lastTapPosition = up.position
                                    }
                                } else {
                                    lastTapTime = 0L
                                }
                                // A tap may interrupt a settle animation. Resume from its current
                                // value instead of snapping back to the last completed page.
                            }
                            ViewerGestureMode.PINCH -> {
                                if (zoom.value <= 1.01f) {
                                    launchContent {
                                        panX.snapTo(0f)
                                        panY.snapTo(0f)
                                    }
                                } else {
                                    settlePan(velocity)
                                }
                            }
                        }
                        if (contentCancelled) {
                            // A direction change can leave another axis offset behind. Settle
                            // each interrupted value without snapping it to its old start.
                            if (mode != ViewerGestureMode.PAGER && pagerOffset.value != 0f) {
                                settlePager(velocity.x)
                            }
                            if (mode != ViewerGestureMode.DISMISS && dismissState.progress.value != 0f) {
                                settleDismiss(velocity.y)
                            }
                            if (mode != ViewerGestureMode.INFO && infoOffset.value != 0f) {
                                settleInfo(velocity.y)
                            }
                        }
                    }
                },
        ) {
            val widthPx = viewportWidth
            val heightPx = viewportHeight
            val currentItem = displayedItem
            if (currentItem == null) {
                LoadingMessage(stringResource(R.string.loading_photo))
            } else {
                val pagerX = pagerOffset.value
                val dismissProgress = dismissState.progress.value
                if (previousItem != null) {
                    ViewerPage(
                        item = previousItem,
                        modifier = Modifier.fillMaxSize(),
                        pageOffsetX = -widthPx + pagerX,
                        pageOffsetY = dismissProgress * heightPx,
                        dismissProgress = dismissProgress,
                        zoom = 1f,
                        panX = 0f,
                        panY = 0f,
                        sharedTransitionScope = null,
                        animationsEnabled = animationsEnabled,
                        sharedElementEnabled = false,
                    )
                }
                ViewerPage(
                    item = currentItem,
                    modifier = Modifier.fillMaxSize(),
                    pageOffsetX = pagerX,
                    pageOffsetY = dismissProgress * heightPx + infoOffset.value,
                    dismissProgress = dismissProgress,
                    zoom = zoom.value,
                    panX = panX.value,
                    panY = panY.value,
                    sharedTransitionScope = sharedTransitionScope,
                    animationsEnabled = animationsEnabled,
                    sharedElementEnabled = sharedElementEnabled,
                    sharedElementVisible = sharedElementVisible,
                )
                if (nextItem != null) {
                    ViewerPage(
                        item = nextItem,
                        modifier = Modifier.fillMaxSize(),
                        pageOffsetX = widthPx + pagerX,
                        pageOffsetY = dismissProgress * heightPx,
                        dismissProgress = dismissProgress,
                        zoom = 1f,
                        panX = 0f,
                        panY = 0f,
                        sharedTransitionScope = null,
                        animationsEnabled = animationsEnabled,
                        sharedElementEnabled = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerPage(
    item: MediaItem,
    modifier: Modifier,
    pageOffsetX: Float,
    pageOffsetY: Float,
    dismissProgress: Float,
    zoom: Float,
    panX: Float,
    panY: Float,
    sharedTransitionScope: SharedTransitionScope?,
    animationsEnabled: Boolean,
    sharedElementEnabled: Boolean,
    sharedElementVisible: Boolean = true,
) {
    BoxWithConstraints(
        modifier = modifier
            .offsetPage(pageOffsetX, pageOffsetY)
            .scale(dismissScale(dismissProgress)),
        contentAlignment = Alignment.Center,
    ) {
        val (imageWidth, imageHeight) = fitViewerSize(
            maxWidth = maxWidth.value,
            maxHeight = maxHeight.value,
            photoWidth = item.width,
            photoHeight = item.height,
        )
        val sharedState = sharedTransitionScope?.let { scope ->
            with(scope) { rememberSharedContentState(key = "media-${item.id}") }
        }
        val sharedModifier = if (sharedElementEnabled && sharedState != null &&
            sharedTransitionScope != null
        ) {
            with(sharedTransitionScope) {
                Modifier.sharedElementWithCallerManagedVisibility(
                    sharedContentState = sharedState,
                    visible = sharedElementVisible,
                    boundsTransform = { _, _ -> sharedBoundsMotionSpec(animationsEnabled) },
                )
            }
        } else {
            Modifier
        }

        Box(
            modifier = sharedModifier
                .size(imageWidth.dp, imageHeight.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            MediaImage(
                item = item,
                modifier = Modifier
                    .fillMaxSize()
                    .offsetPage(panX, panY)
                    .scale(zoom),
                contentScale = ContentScale.Crop,
                contentDescription = stringResource(R.string.photo_full),
            )
        }
    }
}

private fun Modifier.offsetPage(x: Float, y: Float): Modifier = this.then(
    Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) },
)
