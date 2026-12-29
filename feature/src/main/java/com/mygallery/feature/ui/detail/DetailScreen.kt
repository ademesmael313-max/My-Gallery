@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.detail

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.rememberSharedContentState
import androidx.compose.animation.sharedElement
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.feature.R
import com.mygallery.core.domain.MediaItem
import com.mygallery.feature.ui.components.LoadingMessage
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.components.OfflineBanner
import com.mygallery.feature.ui.components.StateMessage
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    mediaId: String,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    onBack: () -> Unit,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val item = state.item

    LaunchedEffect(mediaId) {
        viewModel.load(mediaId)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            if (!state.isOnline) {
                OfflineBanner(
                    title = stringResource(R.string.offline_title),
                    message = stringResource(R.string.offline_message),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                state.isLoading -> LoadingMessage(stringResource(R.string.loading_photo))
                state.errorMessage != null -> StateMessage(
                    icon = Icons.Default.Photo,
                    title = stringResource(R.string.detail_error_title),
                    message = state.errorMessage
                        ?: stringResource(R.string.detail_error_message),
                )
                item == null -> StateMessage(
                    icon = Icons.Default.Photo,
                    title = stringResource(R.string.detail_not_found_title),
                    message = stringResource(R.string.detail_not_found_message),
                )
                else -> DetailContent(
                    item = item,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope,
                )
                }
            }
        }
    }
}

@Composable
private fun DetailContent(
    item: MediaItem,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
) {
    val sharedModifier = with(sharedTransitionScope) {
        Modifier.sharedElement(
            rememberSharedContentState(key = "media-${item.id}"),
            animatedVisibilityScope,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MediaImage(
            item = item,
            modifier = sharedModifier
                .fillMaxWidth()
                .weight(1f)
                .clip(MaterialTheme.shapes.large),
            contentScale = ContentScale.Fit,
            contentDescription = stringResource(R.string.photo_thumbnail),
        )
        Text(
            text = DateFormat.getDateTimeInstance().format(Date(item.takenAt)),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(
                R.string.detail_metadata,
                item.width,
                item.height,
                formatBytes(item.byteCount),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (item.caption.isNotBlank()) {
            Text(
                text = item.caption,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        if (item.albumId != 0L) {
            Text(
                text = stringResource(R.string.detail_album, item.albumId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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
