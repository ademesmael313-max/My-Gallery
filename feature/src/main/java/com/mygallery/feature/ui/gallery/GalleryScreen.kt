@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.ChannelSyncBanner
import com.mygallery.feature.ui.components.LoadingMessage
import com.mygallery.feature.ui.components.OfflineBanner
import com.mygallery.feature.ui.components.StateMessage
import com.mygallery.feature.ui.components.TdlibStatusBanner
import com.mygallery.feature.ui.detail.DetailScreen
import com.mygallery.feature.ui.detail.floatMotionSpec
import com.mygallery.feature.ui.detail.rememberAnimationsEnabled

@Composable
fun GalleryScreen(
    sharedTransitionScope: SharedTransitionScope,
    selection: GallerySelectionState,
    viewModel: GalleryViewModel = hiltViewModel(),
    initialMonth: YearMonth? = null,
    onDiscover: (() -> Unit)? = null,
    onExitMonth: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagingItems = viewModel.mediaItems.collectAsLazyPagingItems()
    val timelineMetadata by viewModel.timelineMetadata.collectAsStateWithLifecycle()
    val cloudMetadata by viewModel.cloudMetadata.collectAsStateWithLifecycle()
    val monthMetadata = remember(timelineMetadata, initialMonth) {
        initialMonth?.let { filter ->
            timelineMetadata.filter { item ->
                item.kind == MediaKind.PHOTO &&
                    YearMonth.from(Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault())) == filter
            }
        } ?: timelineMetadata
    }
    val refreshState = pagingItems.loadState.refresh
    val hasItems = if (initialMonth == null) {
        pagingItems.itemCount > 0 || timelineMetadata.isNotEmpty()
    } else {
        monthMetadata.isNotEmpty()
    }
    val hasPagingError = refreshState is LoadState.Error ||
        pagingItems.loadState.prepend is LoadState.Error ||
        pagingItems.loadState.append is LoadState.Error
    val showLogoutConfirmation = rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    var reportError by remember { mutableStateOf<String?>(null) }
    var viewerVisible by rememberSaveable { mutableStateOf(false) }
    var viewerMediaId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewerInitialItem by remember { mutableStateOf<MediaItem?>(null) }
    var viewerCurrentItem by remember { mutableStateOf<MediaItem?>(null) }
    var viewerSequence by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewerSharedExit by rememberSaveable { mutableStateOf(true) }
    val viewerTransition = remember { MutableTransitionState(viewerVisible) }
    val overlayActive = viewerVisible || viewerTransition.targetState ||
        viewerTransition.currentState || !viewerTransition.isIdle
    val animationsEnabled = rememberAnimationsEnabled()
    // A touch/predictive dismissal keeps the viewer as the shared target until its overlay is
    // removed. Only an ordinary/shared return swaps the source and target visibility.
    val viewerSharedVisible = if (viewerSharedExit) viewerVisible else overlayActive
    val sharedTransitionPending = viewerSharedExit && !viewerTransition.isIdle

    LaunchedEffect(overlayActive) {
        if (!overlayActive) {
            viewerMediaId = null
            viewerInitialItem = null
            viewerCurrentItem = null
            viewerSequence = emptyList()
            viewerSharedExit = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                GalleryTopBar(
                    title = initialMonth?.let {
                        DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()).format(it)
                    } ?: stringResource(R.string.gallery_title),
                    subtitle = if (initialMonth == null) {
                        stringResource(R.string.gallery_subtitle)
                    } else {
                        stringResource(R.string.month_view_subtitle)
                    },
                    onExitMonth = onExitMonth,
                    onDiscover = onDiscover,
                    onRefresh = {
                        pagingItems.refresh()
                        viewModel.syncChannel()
                    },
                    onReport = {
                        reportError = null
                        showReportDialog = true
                    },
                    onLogout = { showLogoutConfirmation.value = true },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
            ) {
                if (!uiState.isOnline) {
                    OfflineBanner(
                        title = stringResource(R.string.offline_title),
                        message = stringResource(R.string.offline_message),
                    )
                }
                TdlibStatusBanner(state = uiState.tdlib)
                ChannelSyncBanner(
                    state = uiState.sync,
                    onRetry = { viewModel.syncChannel() },
                )
                uiState.actionMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    when {
                        refreshState is LoadState.Loading && !hasItems -> {
                            LoadingMessage(stringResource(R.string.loading_gallery))
                        }
                        refreshState is LoadState.Error && !hasItems -> {
                            StateMessage(
                                icon = Icons.Default.Refresh,
                                title = stringResource(R.string.error_gallery_title),
                                message = stringResource(R.string.error_gallery_message),
                                actionLabel = stringResource(R.string.retry),
                                onAction = { pagingItems.retry() },
                            )
                        }
                        !hasItems -> {
                            StateMessage(
                                icon = if (uiState.isOnline) Icons.Default.Photo else Icons.Default.WifiOff,
                                title = stringResource(
                                    if (uiState.isOnline) R.string.empty_gallery_title
                                    else R.string.empty_offline_title,
                                ),
                                message = stringResource(
                                    if (uiState.isOnline) R.string.empty_gallery_message
                                    else R.string.empty_offline_message,
                                ),
                                actionLabel = stringResource(R.string.report_problem_action),
                                onAction = {
                                    reportError = null
                                    showReportDialog = true
                                },
                            )
                        }
                        else -> {
                            if (hasPagingError) {
                                RefreshErrorBanner(onRetry = { pagingItems.retry() })
                            }
                            TimelineGrid(
                                pagingItems = pagingItems,
                                sharedTransitionScope = sharedTransitionScope,
                                focusedMediaId = viewerMediaId,
                                focusedItem = viewerCurrentItem,
                                viewerSharedVisible = viewerSharedVisible,
                                sharedTransitionPending = sharedTransitionPending,
                                retainFocusedTile = overlayActive,
                                downloadsEnabled = !overlayActive,
                                animationsEnabled = animationsEnabled,
                                onOpenMedia = { item, sequence ->
                                    selection.finish()
                                    viewModel.setVisibleItems(emptyList())
                                    viewerInitialItem = item
                                    viewerCurrentItem = item
                                    viewerSequence = sequence
                                    viewerMediaId = item.id
                                    viewerSharedExit = true
                                    viewerVisible = true
                                    viewerTransition.targetState = true
                                },
                                onVisibleItemsChanged = viewModel::setVisibleItems,
                                metadata = timelineMetadata,
                                cloudMetadata = cloudMetadata,
                                selection = selection,
                                monthFilter = initialMonth,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visibleState = viewerTransition,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(animationSpec = floatMotionSpec(animationsEnabled)),
            exit = fadeOut(animationSpec = floatMotionSpec(animationsEnabled)),
        ) {
            val id = viewerMediaId
            if (id != null) {
                DetailScreen(
                    mediaId = id,
                    initialItem = viewerInitialItem,
                    viewerSequence = viewerSequence,
                    sharedTransitionScope = sharedTransitionScope,
                    sharedElementEnabled = viewerSharedExit || overlayActive,
                    sharedElementVisible = viewerSharedVisible,
                    downloadsEnabled = viewerVisible,
                    onDismiss = { sharedElement ->
                        viewModel.setVisibleItems(emptyList())
                        viewerSharedExit = sharedElement
                        viewerVisible = false
                        viewerTransition.targetState = false
                    },
                    onCurrentMediaChanged = { viewerMediaId = it },
                    onCurrentItemChanged = { item ->
                        if (item != null) viewerCurrentItem = item
                    },
                )
            }
        }

        if (showReportDialog) {
            GalleryReportDialog(
                errorMessage = reportError,
                onDismiss = {
                    showReportDialog = false
                    reportError = null
                },
                onShare = { description ->
                    reportError = null
                    try {
                        shareGalleryProblemReport(
                            context = context,
                            description = description,
                            diagnostics = galleryProblemDiagnostics(
                                context = context,
                                state = uiState,
                                itemCount = pagingItems.itemCount,
                            ),
                        )
                        showReportDialog = false
                    } catch (_: Exception) {
                        reportError = context.getString(R.string.report_share_error)
                    }
                },
            )
        }

        if (showLogoutConfirmation.value) {
            AlertDialog(
                onDismissRequest = { showLogoutConfirmation.value = false },
                title = { Text(stringResource(R.string.logout_title)) },
                text = { Text(stringResource(R.string.logout_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.logout()
                            showLogoutConfirmation.value = false
                        },
                    ) {
                        Text(stringResource(R.string.logout_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showLogoutConfirmation.value = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun RefreshErrorBanner(onRetry: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.error_with_cached_message),
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun GalleryTopBar(
    title: String,
    subtitle: String,
    onExitMonth: (() -> Unit)?,
    onDiscover: (() -> Unit)?,
    onRefresh: () -> Unit,
    onReport: () -> Unit,
    onLogout: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars),
        color = MaterialTheme.colorScheme.background,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onExitMonth != null) {
                IconButton(onClick = onExitMonth) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onDiscover != null) {
                IconButton(onClick = onDiscover) {
                    Icon(
                        imageVector = Icons.Default.Explore,
                        contentDescription = stringResource(R.string.discover_title),
                    )
                }
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.refresh_gallery),
                )
            }
            IconButton(onClick = onReport) {
                Icon(
                    imageVector = Icons.Default.BugReport,
                    contentDescription = stringResource(R.string.report_problem_action),
                )
            }
            IconButton(onClick = onLogout) {
                Icon(
                    imageVector = Icons.Default.Logout,
                    contentDescription = stringResource(R.string.logout),
                )
            }
        }
    }
}
