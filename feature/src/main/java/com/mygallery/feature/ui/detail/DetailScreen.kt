@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.detail

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.viewer.clamp01
import com.mygallery.core.viewer.viewerWindow
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.LoadingMessage
import com.mygallery.feature.ui.components.OfflineBanner
import com.mygallery.feature.ui.components.StateMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    mediaId: String,
    initialItem: MediaItem? = null,
    viewerSequence: List<String> = emptyList(),
    sharedTransitionScope: SharedTransitionScope,
    sharedElementEnabled: Boolean = true,
    sharedElementVisible: Boolean = true,
    downloadsEnabled: Boolean = true,
    includeLocked: Boolean = false,
    onDismiss: (Boolean) -> Unit,
    onCurrentMediaChanged: (String) -> Unit,
    onCurrentItemChanged: (MediaItem?) -> Unit = {},
    onEdit: ((MediaItem) -> Unit)? = null,
    viewModel: DetailViewModel = hiltViewModel(),
    ambientMode: Boolean = false,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val videoActionMessage by viewModel.videoActionMessage.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val animationsEnabled = rememberAnimationsEnabled()
    val dismissState = remember { ViewerDismissState() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var infoVisible by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(mediaId, viewerSequence, includeLocked) {
        infoVisible = false
        viewModel.load(mediaId, viewerSequence, includeLocked)
    }
    LaunchedEffect(downloadsEnabled) {
        infoVisible = false
        if (downloadsEnabled) {
            dismissState.cancelAnimation()
            dismissState.progress.snapTo(0f)
        }
    }
    LaunchedEffect(
        state.items,
        state.item,
        initialItem,
        mediaId,
        viewerSequence,
        downloadsEnabled,
        includeLocked,
    ) {
        if (!downloadsEnabled) {
            viewModel.setVisibleItems(emptyList())
            return@LaunchedEffect
        }
        val visibleIds = viewerSequence.takeIf { it.isNotEmpty() }?.let {
            viewerWindow(it, mediaId).toSet()
        }
        val stateMatchesCurrent = state.item?.id == mediaId || state.items.any { it.id == mediaId }
        val candidates = (state.items + listOfNotNull(state.item))
            .filter {
                (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
                    !isTimeCapsuleHidden(it.capsuleUntil)
            }
        val visibleItems = if (stateMatchesCurrent) {
            candidates
                .filter { visibleIds == null || it.id in visibleIds }
                .distinctBy { it.id }
        } else {
            initialItem?.takeIf {
                it.id == mediaId && (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
                    !isTimeCapsuleHidden(it.capsuleUntil) &&
                    (visibleIds == null || it.id in visibleIds)
            }?.let { listOf(it) }.orEmpty()
        }
        viewModel.setVisibleItems(visibleItems)
    }
    val seededItem = state.item?.takeIf {
        it.id == mediaId && !it.isPlaceholder && (includeLocked || !it.isLocked) &&
            it.trashedAt == 0L && !isTimeCapsuleHidden(it.capsuleUntil)
    } ?: state.items.firstOrNull {
        it.id == mediaId && !it.isPlaceholder && (includeLocked || !it.isLocked) &&
            it.trashedAt == 0L && !isTimeCapsuleHidden(it.capsuleUntil)
    } ?: initialItem?.takeIf {
        it.id == mediaId && (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
            !isTimeCapsuleHidden(it.capsuleUntil)
    } ?: state.item?.takeIf {
        it.id == mediaId && (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
            !isTimeCapsuleHidden(it.capsuleUntil)
    } ?: state.items.firstOrNull {
        it.id == mediaId && (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
            !isTimeCapsuleHidden(it.capsuleUntil)
    }
    val hasSequence = viewerSequence.contains(mediaId)
    val sequenceWindow = if (hasSequence) viewerWindow(viewerSequence, mediaId) else null
    val navigationPreviousId = state.previousId
    val navigationNextId = state.nextId
    val viewerItems = state.items
        .filter {
            (includeLocked || !it.isLocked) && it.trashedAt == 0L &&
                !isTimeCapsuleHidden(it.capsuleUntil) &&
                (sequenceWindow == null || it.id in sequenceWindow)
        }
        .toMutableList()
    if (seededItem != null) {
        val seededIndex = viewerItems.indexOfFirst { it.id == seededItem.id }
        if (seededIndex >= 0) {
            if (viewerItems[seededIndex].isPlaceholder && !seededItem.isPlaceholder) {
                viewerItems[seededIndex] = seededItem
            }
        } else {
            val nextIndex = navigationNextId?.let { id -> viewerItems.indexOfFirst { it.id == id } }
                ?.takeIf { it >= 0 }
            val previousIndex = navigationPreviousId?.let { id -> viewerItems.indexOfFirst { it.id == id } }
            val insertionIndex = nextIndex ?: (previousIndex?.plus(1)) ?: viewerItems.size
            viewerItems.add(insertionIndex.coerceIn(0, viewerItems.size), seededItem)
        }
    }
    val currentItem = seededItem ?: viewerItems.firstOrNull { it.id == mediaId }
    val videoItem = currentItem?.takeIf { it.kind == MediaKind.VIDEO && !it.isPlaceholder }
    LaunchedEffect(currentItem) {
        onCurrentItemChanged(currentItem)
    }
    val ambientColor = rememberAmbientColor(currentItem)
    val titleItem = currentItem?.takeIf { !it.isPlaceholder }
    // Do not toggle an initialItem before Room has supplied its matching full entity. The
    // optimistic override is applied to that entity by DetailViewModel as soon as it arrives.
    val heartItem = state.item?.takeIf { it.id == mediaId && !it.isPlaceholder }
        ?: state.items.firstOrNull { it.id == mediaId && !it.isPlaceholder }
    val viewerTitle = if (ambientMode) {
        stringResource(R.string.ambient_frame_title)
    } else {
        titleItem?.let { item ->
            val title = item.caption.ifBlank { item.fileName }
            if (title.isBlank()) photoDateLabel(item) else "$title  •  ${photoDateLabel(item)}"
        } ?: stringResource(
            if (titleItem?.kind == MediaKind.VIDEO) R.string.detail_video_title else R.string.detail_title,
        )
    }

    val requestBack: (Boolean) -> Unit = { sharedElement ->
        infoVisible = false
        dismissState.cancelAnimation()
        dismissState.animationJob = scope.launch {
            if (dismissState.progress.value > 0f) {
                dismissState.progress.animateTo(
                    targetValue = 0f,
                    animationSpec = floatMotionSpec(animationsEnabled),
                )
            }
            currentCoroutineContext().ensureActive()
            onDismiss(sharedElement)
        }
    }

    // PredictiveBackHandler also receives ordinary back completion. Keeping one handler avoids
    // competing callbacks while the info sheet is open and lets either gesture interrupt the other.
    PredictiveBackHandler(enabled = true) { progress ->
        if (!downloadsEnabled) {
            // The overlay is still leaving; consume back instead of falling through to navigation.
            try {
                progress.collect { }
            } catch (error: CancellationException) {
                throw error
            }
        } else if (infoVisible) {
            try {
                progress.collect { }
                infoVisible = false
            } catch (error: CancellationException) {
                throw error
            }
        } else {
            var sawProgress = false
            var ticked = false
            try {
                progress.collect { event ->
                    sawProgress = true
                    dismissState.cancelAnimation()
                    dismissState.progress.snapTo(clamp01(event.progress))
                    if (event.progress > 0.15f && !ticked) {
                        ticked = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
                if (sawProgress) {
                    dismissState.animationJob = scope.launch {
                        dismissState.progress.animateTo(
                            targetValue = 1f,
                            animationSpec = floatMotionSpec(animationsEnabled),
                        )
                        currentCoroutineContext().ensureActive()
                        onDismiss(false)
                    }
                } else {
                    requestBack(true)
                }
            } catch (error: CancellationException) {
                dismissState.cancelAnimation()
                dismissState.animationJob = scope.launch {
                    dismissState.progress.animateTo(
                        targetValue = 0f,
                        animationSpec = floatMotionSpec(animationsEnabled),
                    )
                }
                throw error
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(downloadsEnabled) {
                    if (!downloadsEnabled) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            do {
                                val event = awaitPointerEvent()
                                event.changes.forEach { if (it.pressed) it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ambientColor.copy(alpha = 1f - dismissState.progress.value)),
            ) {
                when {
                    state.errorMessage != null -> StateMessage(
                        icon = Icons.Default.Photo,
                        title = stringResource(R.string.detail_error_title),
                        message = state.errorMessage
                            ?: stringResource(R.string.detail_error_message),
                    )
                    currentItem == null && state.isLoading -> LoadingMessage(
                        stringResource(R.string.loading_photo),
                    )
                    currentItem == null && state.items.isEmpty() -> StateMessage(
                        icon = Icons.Default.Photo,
                        title = stringResource(R.string.detail_not_found_title),
                        message = stringResource(R.string.detail_not_found_message),
                    )
                    videoItem != null -> videoItem.let { item ->
                        VideoPlayer(
                            item = item,
                            interactive = downloadsEnabled && !ambientMode && !infoVisible,
                            download = viewModel::downloadVideo,
                            rangeDownload = viewModel::downloadVideoRange,
                            cancelDownload = viewModel::cancelVideoDownload,
                            onDismiss = requestBack,
                            onShowInfo = { infoVisible = true },
                            onShare = { activity?.let { viewModel.shareVideo(item, it) } },
                            onSave = { viewModel.saveVideo(item) },
                        )
                    }
                    else -> PhotoViewer(
                        mediaId = mediaId,
                        stateItem = currentItem,
                        items = viewerItems,
                        previousId = navigationPreviousId,
                        nextId = navigationNextId,
                        sharedTransitionScope = sharedTransitionScope,
                        dismissState = dismissState,
                        animationsEnabled = animationsEnabled,
                        sharedElementEnabled = sharedElementEnabled,
                        sharedElementVisible = sharedElementVisible,
                        interactive = downloadsEnabled && !ambientMode,
                        onSelectMedia = { item ->
                            infoVisible = false
                            viewModel.load(item.id, viewerSequence, includeLocked)
                            onCurrentMediaChanged(item.id)
                            onCurrentItemChanged(item)
                        },
                        onDismiss = onDismiss,
                        onShowInfo = {
                            if (currentItem != null && !currentItem.isPlaceholder) infoVisible = true
                        },
                    )
                }

                TopAppBar(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .alpha((1f - dismissState.progress.value).coerceIn(0f, 1f)),
                    title = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = viewerTitle,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (!ambientMode) {
                                if (heartItem != null) {
                                    LiquidHeartButton(
                                        itemId = heartItem.id,
                                        isFavorite = heartItem.isFavorite,
                                        favoriteRevision = state.favoriteRevision,
                                        favoritePending = heartItem.id in state.favoritePendingIds,
                                        animationsEnabled = animationsEnabled,
                                        enabled = downloadsEnabled,
                                        onToggle = {
                                            viewModel.toggleFavorite(
                                                heartItem.id,
                                                heartItem.isFavorite,
                                            )
                                        },
                                    )
                                } else {
                                    // Keep the action space stable without animating a placeholder.
                                    Spacer(modifier = Modifier.size(48.dp))
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { requestBack(true) }, enabled = downloadsEnabled) {
                            Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                                tint = Color.White,
                            )
                        }
                    },
                    actions = {
                        if (!ambientMode) {
                            onEdit?.let { editCallback ->
                                IconButton(
                                    enabled = currentItem != null &&
                                        currentItem.kind == MediaKind.PHOTO &&
                                        !currentItem.isPlaceholder && downloadsEnabled,
                                    onClick = {
                                        infoVisible = false
                                        currentItem?.let(editCallback)
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = stringResource(R.string.edit_photo_copy),
                                        tint = Color.White,
                                    )
                                }
                            }
                            IconButton(
                                enabled = currentItem != null && !currentItem.isPlaceholder &&
                                    downloadsEnabled,
                                onClick = { infoVisible = true },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = stringResource(R.string.info_title),
                                    tint = Color.White,
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White,
                    ),
                )

                if (state.favoriteSaveError) {
                    Snackbar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp),
                    ) {
                        Text(stringResource(R.string.favorite_save_error))
                    }
                }

                videoActionMessage?.let { message ->
                    Snackbar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp),
                    ) {
                        Text(message)
                    }
                }

                if (!state.isOnline) {
                    OfflineBanner(
                        title = stringResource(R.string.offline_title),
                        message = stringResource(R.string.offline_message),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 64.dp),
                    )
                }
            }

            InfoSheet(
                item = currentItem,
                visible = !ambientMode && infoVisible && downloadsEnabled &&
                    currentItem?.isPlaceholder == false,
                animationsEnabled = animationsEnabled,
                onDismiss = { infoVisible = false },
            )
        }
    }
}
