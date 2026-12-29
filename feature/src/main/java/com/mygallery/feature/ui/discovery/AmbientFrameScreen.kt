@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.discovery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.StateMessage
import com.mygallery.feature.ui.detail.DetailScreen
import com.mygallery.feature.ui.gallery.GalleryViewModel
import kotlinx.coroutines.delay

private const val AMBIENT_SLIDE_MILLIS = 5_000L

/** A read-only slideshow whose timer is active only while the device is charging. */
@Composable
fun AmbientFrameScreen(
    sharedTransitionScope: SharedTransitionScope,
    viewModel: GalleryViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val charging = rememberIsCharging(context)
    val metadata by viewModel.timelineMetadata.collectAsStateWithLifecycle()
    val sequence = remember(metadata) {
        metadata.filter { it.takenAt > 0L }.map { it.toPlaceholderMedia() }
            .filter { it.kind == MediaKind.PHOTO && !it.isLocked && it.trashedAt == 0L }
            .map { it.id }
    }
    var currentId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(sequence) {
        val id = currentId
        if (id == null || id !in sequence) currentId = sequence.firstOrNull()
    }
    LaunchedEffect(charging, currentId, sequence) {
        val id = currentId ?: return@LaunchedEffect
        if (!charging || sequence.size < 2) return@LaunchedEffect
        delay(AMBIENT_SLIDE_MILLIS)
        val index = sequence.indexOf(id)
        if (index >= 0) currentId = sequence[(index + 1) % sequence.size]
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val id = currentId
        if (id != null) {
            DetailScreen(
                mediaId = id,
                initialItem = metadata.firstOrNull { it.id == id }?.toPlaceholderMedia(),
                viewerSequence = sequence,
                sharedTransitionScope = sharedTransitionScope,
                sharedElementEnabled = false,
                sharedElementVisible = false,
                ambientMode = true,
                onDismiss = { onDismiss() },
                onCurrentMediaChanged = { currentId = it },
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = stringResource(
                        if (charging) R.string.ambient_frame_playing
                        else R.string.ambient_frame_paused,
                    ),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else {
            StateMessage(
                icon = Icons.Default.Photo,
                title = stringResource(R.string.ambient_frame_empty_title),
                message = stringResource(R.string.ambient_frame_empty_message),
                actionLabel = stringResource(R.string.back),
                onAction = onDismiss,
            )
        }
    }
}

@Composable
private fun rememberIsCharging(context: Context): Boolean {
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                charging = intent.isCharging()
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        // This is a system battery broadcast; exported registration is required on some releases.
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return charging
}

private fun Intent.isCharging(): Boolean = getIntExtra(
    BatteryManager.EXTRA_STATUS,
    BatteryManager.BATTERY_STATUS_UNKNOWN,
) == BatteryManager.BATTERY_STATUS_CHARGING
