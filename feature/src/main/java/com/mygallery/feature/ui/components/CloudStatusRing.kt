package com.mygallery.feature.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mygallery.core.domain.CloudVisualState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.cloudStateFor
import com.mygallery.feature.R

/** A compact, high-contrast status badge for photo tiles. */
@Composable
fun CloudStatusRing(
    item: MediaItem,
    modifier: Modifier = Modifier,
) {
    val state = cloudStateFor(item)
    if (state == CloudVisualState.NONE) return
    val (color, description, icon) = when (state) {
        CloudVisualState.CLOUD_ONLY -> Triple(
            Color.White,
            stringResource(R.string.cloud_status_cloud),
            Icons.Default.Cloud,
        )
        CloudVisualState.DOWNLOADING -> Triple(
            Color(0xFFFFD54F),
            stringResource(R.string.cloud_status_downloading),
            Icons.Default.Download,
        )
        CloudVisualState.SAVED_OFFLINE -> Triple(
            Color(0xFF81C784),
            stringResource(R.string.cloud_status_saved),
            Icons.Default.Check,
        )
        CloudVisualState.NONE -> return
    }
    Box(
        modifier = modifier
            .size(22.dp)
            .background(Color.Black.copy(alpha = 0.62f), CircleShape)
            .border(1.dp, color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier.size(13.dp),
            tint = color,
        )
    }
}
