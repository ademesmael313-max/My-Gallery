@file:OptIn(UnstableApi::class)

package com.mygallery.feature.ui.detail

import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem as PlayerMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.formatVideoDuration
import com.mygallery.core.domain.isCompleteVideoFile
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.MediaImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/** Complete-file and bounded-range Media3 playback for verified gallery videos. */
@Composable
fun VideoPlayer(
    item: MediaItem,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    download: suspend (MediaItem, (Float) -> Unit) -> String?,
    rangeDownload: TdlibRangeDownload,
    cancelDownload: (MediaItem) -> Unit,
    onDismiss: (Boolean) -> Unit,
    onShowInfo: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    val view = LocalView.current
    val player = remember(item.id) { ExoPlayer.Builder(context).build() }

    var localPath by remember(item.id) { mutableStateOf(completeVideoPath(item)) }
    var remotePlayback by remember(item.id) { mutableStateOf(false) }
    var streaming by remember(item.id) { mutableStateOf(false) }
    var downloading by remember(item.id) { mutableStateOf(false) }
    var cancelling by remember(item.id) { mutableStateOf(false) }
    var downloadProgress by remember(item.id) { mutableFloatStateOf(0f) }
    var downloadError by remember(item.id) { mutableStateOf<String?>(null) }
    var playerError by remember(item.id) { mutableStateOf<String?>(null) }
    var isPlaying by remember(item.id) { mutableStateOf(false) }
    var muted by remember(item.id) { mutableStateOf(false) }
    var rotationDegrees by rememberSaveable(item.id) { mutableIntStateOf(0) }
    var fullscreen by rememberSaveable(item.id) { mutableStateOf(false) }
    var resumeWhenActive by remember(item.id) { mutableStateOf(false) }
    var downloadJob by remember(item.id) { mutableStateOf<Job?>(null) }
    val playbackPosition = rememberSaveable(item.id) { mutableLongStateOf(0L) }
    val playbackDuration = remember(item.id) { mutableLongStateOf(0L) }
    val seeking = remember(item.id) { mutableStateOf(false) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnShowInfo by rememberUpdatedState(onShowInfo)
    val currentInteractive by rememberUpdatedState(interactive)

    fun playSource(uri: Uri, path: String?, remote: Boolean) {
        playerError = null
        val dataSourceFactory = TdlibVideoDataSourceFactory(
            item = item,
            mediaUri = uri,
            localPath = path,
            rangeDownload = rangeDownload,
            cancelDownload = cancelDownload,
            onProgress = { progress ->
                val normalized = progress.coerceIn(0f, 1f)
                downloadProgress = normalized
                if (remote) streaming = normalized < 1f
            },
        )
        player.setMediaSource(
            ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(PlayerMediaItem.fromUri(uri)),
        )
        remotePlayback = remote
        streaming = remote
        player.prepare()
        if (playbackPosition.longValue > 0L) player.seekTo(playbackPosition.longValue)
        if (currentInteractive) {
            player.playWhenReady = true
            player.play()
        } else {
            player.pause()
        }
    }

    fun playPath(path: String) = playSource(Uri.fromFile(File(path)), path, remote = false)

    fun playRemote() {
        if (!interactive || downloading || cancelling) return
        downloadError = null
        playerError = null
        downloadProgress = 0f
        playSource(remoteVideoUri(item), path = null, remote = true)
    }

    fun startDownload() {
        if (!interactive || downloading || cancelling) return
        val cached = completeVideoPath(item) ?: localPath?.takeIf { isCompleteVideoFile(item, it) }
        if (cached != null) {
            localPath = cached
            playerError = null
            playPath(cached)
            return
        }
        if (remotePlayback) {
            player.stop()
            streaming = false
            remotePlayback = false
        }
        downloadJob?.cancel()
        downloadError = null
        playerError = null
        downloadProgress = 0f
        downloading = true
        downloadJob = scope.launch {
            try {
                val path = download(item) { progress ->
                    downloadProgress = progress.coerceIn(0f, 1f)
                }
                val completePath = path?.takeIf { isCompleteVideoFile(item, it) }
                if (completePath != null) {
                    localPath = completePath
                } else {
                    downloadError = context.getString(R.string.video_download_unavailable)
                }
            } catch (_: CancellationException) {
                // Cancellation is also used when this player leaves the screen.
            } catch (_: Exception) {
                downloadError = context.getString(R.string.video_download_failed)
            } finally {
                downloading = false
            }
        }
    }

    fun cancelCurrentDownload() {
        if ((!downloading && !streaming) || cancelling) return
        cancelling = true
        try {
            // This registers native cancellation before the coroutine is cancelled. The
            // controller retains request ownership until TDLib confirms cancellation.
            cancelDownload(item)
        } catch (_: Exception) {
            downloadError = context.getString(R.string.video_cancel_failed)
        } finally {
            downloadJob?.cancel()
            if (streaming) {
                player.stop()
                streaming = false
                remotePlayback = false
            }
            downloading = false
            cancelling = false
        }
    }

    fun togglePlay() {
        if (!interactive || downloading || cancelling) return
        val path = localPath?.takeIf { isCompleteVideoFile(item, it) }
        if (path == null && !remotePlayback) {
            playRemote()
        } else if (player.isPlaying) {
            resumeWhenActive = false
            player.pause()
        } else if (player.playbackState == Player.STATE_IDLE ||
            player.currentMediaItem == null
        ) {
            if (path != null) playPath(path) else playRemote()
        } else if (player.playbackState == Player.STATE_ENDED) {
            playbackPosition.longValue = 0L
            player.seekTo(0L)
            playerError = null
            resumeWhenActive = false
            player.playWhenReady = true
            player.play()
        } else {
            playerError = null
            resumeWhenActive = false
            player.playWhenReady = true
            player.play()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    streaming = false
                    playbackDuration.longValue = player.duration.coerceAtLeast(0L)
                }
                if (playbackState == Player.STATE_ENDED) {
                    streaming = false
                    isPlaying = false
                    resumeWhenActive = false
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                streaming = false
                playerError = context.getString(R.string.video_playback_failed)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (currentCoroutineContext().isActive) {
            if (!seeking.value) {
                playbackPosition.longValue = player.currentPosition.coerceAtLeast(0L)
            }
            if (player.duration >= 0L) playbackDuration.longValue = player.duration
            delay(250L)
        }
    }

    LaunchedEffect(localPath, player) {
        val path = localPath ?: return@LaunchedEffect
        playPath(path)
    }

    LaunchedEffect(item.localPath) {
        val path = completeVideoPath(item)
        if (path != null && !downloading) localPath = path
    }

    LaunchedEffect(item.id, interactive) {
        if (interactive && localPath == null && !remotePlayback) playRemote()
    }

    LaunchedEffect(interactive, player) {
        if (!interactive) {
            if (player.isPlaying) resumeWhenActive = true
            player.pause()
        } else if (resumeWhenActive && (localPath != null || remotePlayback)) {
            resumeWhenActive = false
            player.playWhenReady = true
            player.play()
        }
    }

    val lifecycleObserver = remember(lifecycleOwner, player) {
        LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    if (player.isPlaying) resumeWhenActive = true
                    player.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (currentInteractive && resumeWhenActive &&
                        (localPath != null || remotePlayback)
                    ) {
                        resumeWhenActive = false
                        player.playWhenReady = true
                        player.play()
                    }
                }
                else -> Unit
            }
        }
    }
    DisposableEffect(lifecycleOwner, lifecycleObserver) {
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose { lifecycleOwner.lifecycle.removeObserver(lifecycleObserver) }
    }

    LaunchedEffect(fullscreen, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        if (fullscreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            activity?.let {
                WindowCompat.getInsetsController(it.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler(enabled = fullscreen) {
        fullscreen = false
    }

    DisposableEffect(item.id) {
        onDispose {
            if (downloading || streaming || remotePlayback) {
                try {
                    cancelDownload(item)
                } catch (_: Exception) {
                    // The next download still performs all identity and ownership checks.
                }
                downloadJob?.cancel()
                if (remotePlayback) player.stop()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val path = localPath
        val playbackVisible = path != null || remotePlayback
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!playbackVisible) {
                MediaImage(
                    item = item,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .rotate(rotationDegrees.toFloat()),
                    factory = { androidContext ->
                        PlayerView(androidContext).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    update = { it.player = player },
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = {
                    if (fullscreen) fullscreen = false else currentOnDismiss(false)
                }) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.close_video),
                        tint = Color.White,
                    )
                }
                IconButton(onClick = { currentOnShowInfo() }) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = stringResource(R.string.info_title),
                        tint = Color.White,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        muted = !muted
                        player.volume = if (muted) 0f else 1f
                    },
                    enabled = interactive && playbackVisible,
                ) {
                    Icon(
                        imageVector = if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = stringResource(
                            if (muted) R.string.unmute_video else R.string.mute_video,
                        ),
                        tint = Color.White,
                    )
                }
                IconButton(onClick = { rotationDegrees = (rotationDegrees + 90) % 360 }) {
                    Icon(
                        imageVector = Icons.Filled.RotateRight,
                        contentDescription = stringResource(R.string.rotate_video),
                        tint = Color.White,
                    )
                }
                IconButton(onClick = { fullscreen = !fullscreen }) {
                    Icon(
                        imageVector = if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        contentDescription = stringResource(
                            if (fullscreen) R.string.exit_fullscreen_video else R.string.fullscreen_video,
                        ),
                        tint = Color.White,
                    )
                }
            }

            if (downloading || streaming || cancelling || downloadError != null || playerError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (downloading || streaming || cancelling) {
                        Text(
                            text = context.getString(
                                R.string.downloading_video,
                                (downloadProgress * 100).roundToInt(),
                            ),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier
                                .padding(vertical = 12.dp)
                                .width(240.dp),
                        )
                        TextButton(
                            onClick = ::cancelCurrentDownload,
                            enabled = !cancelling,
                        ) {
                            Text(stringResource(R.string.cancel_download), color = Color.White)
                        }
                    } else {
                        Text(
                            text = downloadError ?: playerError
                                ?: context.getString(R.string.video_playback_failed),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton(onClick = ::startDownload) {
                            Text(stringResource(R.string.retry), color = Color.White)
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.82f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::togglePlay, enabled = interactive) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(
                        if (isPlaying) R.string.pause_video else R.string.play_video,
                    ),
                    tint = Color.White,
                )
            }
            val durationMs = playbackDuration.longValue.takeIf { it > 0L }
                ?: item.duration.times(1_000L).coerceAtLeast(0L)
            Slider(
                value = playbackPosition.longValue.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                onValueChange = { value ->
                    seeking.value = true
                    playbackPosition.longValue = value.toLong()
                },
                onValueChangeFinished = {
                    player.seekTo(playbackPosition.longValue)
                    seeking.value = false
                },
                enabled = interactive && playbackVisible && durationMs > 0L,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${formatVideoDuration(playbackPosition.longValue / 1_000L)} / " +
                    formatVideoDuration(durationMs / 1_000L),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
            )
            IconButton(
                onClick = onShare,
                enabled = interactive && path != null && !downloading && !cancelling,
            ) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = stringResource(R.string.share_video),
                    tint = Color.White,
                )
            }
            IconButton(
                onClick = if (path != null) onSave else ::startDownload,
                enabled = interactive && (path != null || remotePlayback) &&
                    !downloading && !cancelling,
            ) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = stringResource(
                        if (path != null) R.string.save_video else R.string.download_original,
                    ),
                    tint = Color.White,
                )
            }
        }
    }
}

private fun completeVideoPath(item: MediaItem): String? =
    item.localPath?.takeIf { isCompleteVideoFile(item, it) }

private fun remoteVideoUri(item: MediaItem): Uri = Uri.Builder()
    .scheme("tdlib")
    .authority("video")
    .appendPath(item.id)
    .build()
