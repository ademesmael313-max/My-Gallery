@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.gallery

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.rememberSharedContentState
import androidx.compose.animation.sharedElement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.mygallery.core.domain.MediaItem
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.ChannelSyncBanner
import com.mygallery.feature.ui.components.LoadingMessage
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.components.OfflineBanner
import com.mygallery.feature.ui.components.StateMessage
import com.mygallery.feature.ui.components.TdlibStatusBanner

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onOpenMedia: (String) -> Unit,
    viewModel: GalleryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagingItems = viewModel.mediaItems.collectAsLazyPagingItems()
    val refreshState = pagingItems.loadState.refresh
    val hasItems = pagingItems.itemCount > 0
    val hasPagingError = refreshState is LoadState.Error ||
        pagingItems.loadState.prepend is LoadState.Error ||
        pagingItems.loadState.append is LoadState.Error
    val showLogoutConfirmation = rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.gallery_title))
                        Text(
                            text = stringResource(R.string.gallery_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    IconButton(onClick = { showLogoutConfirmation.value = true }) {
                        Icon(
                            imageVector = Icons.Default.Logout,
                            contentDescription = stringResource(R.string.logout),
                        )
                    }
                },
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
                        )
                    }
                    else -> {
                        if (hasPagingError) {
                            RefreshErrorBanner(onRetry = { pagingItems.retry() })
                        }
                        GalleryGrid(
                            pagingItems = pagingItems,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope,
                            onOpenMedia = onOpenMedia,
                        )
                    }
                }
            }
        }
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

@Composable
private fun GalleryGrid(
    pagingItems: LazyPagingItems<MediaItem>,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onOpenMedia: (String) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 160.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(
            count = pagingItems.itemCount,
            key = { index -> pagingItems.peek(index)?.id ?: "loading-$index" },
        ) { index ->
            val item = pagingItems[index]
            if (item != null) {
                MediaGridItem(
                    item = item,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                    onOpenMedia = onOpenMedia,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Photo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaGridItem(
    item: MediaItem,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onOpenMedia: (String) -> Unit,
) {
    val sharedModifier = with(sharedTransitionScope) {
        Modifier.sharedElement(
            rememberSharedContentState(key = "media-${item.id}"),
            animatedVisibilityScope,
        )
    }

    MediaImage(
        item = item,
        modifier = sharedModifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .padding(4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { onOpenMedia(item.id) },
        contentDescription = stringResource(R.string.photo_thumbnail),
    )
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
