package com.mygallery.feature.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.theme.GallerySpacing
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.ChannelSyncStatus
import com.mygallery.feature.R

@Composable
fun ChannelSyncBanner(
    state: ChannelSyncState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.status == ChannelSyncStatus.IDLE || state.status == ChannelSyncStatus.COMPLETE) return
    val isError = state.status == ChannelSyncStatus.ERROR
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    val message = if (isError) {
        UserErrorMessage.fromMessage(
            state.message,
            stringResource(R.string.sync_error_message),
        )
    } else {
        state.message ?: stringResource(R.string.sync_in_progress_message)
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(GallerySpacing.small),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(GallerySpacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isError) {
                Icon(Icons.Default.Error, contentDescription = null, tint = contentColor)
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = contentColor,
                    strokeWidth = 2.dp,
                )
            }
            Spacer(modifier = Modifier.width(GallerySpacing.medium))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (isError) R.string.sync_error_title else R.string.sync_in_progress_title,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentColor,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            if (isError) {
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
    }
}
