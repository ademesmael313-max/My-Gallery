# LiquidHeartButton implementation and phone checklist

## Files

- New composable: `feature/src/main/java/com/mygallery/feature/ui/detail/LiquidHeartButton.kt`
- Viewer integration: `feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt`
- Optimistic state, ordered writes, rollback, and Room synchronization: `feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt`
- Labels and error text: `feature/src/main/res/values/strings.xml`

The control uses one normalized `Animatable` timeline. A tap returns a synchronous value/revision so rapid taps can reverse the current animation before Room recomposes. Room remains authoritative; optimistic overrides are released as Room confirms or replaces them.

## Full new-composable code

```kotlin
package com.mygallery.feature.ui.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mygallery.feature.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.sin

/** The synchronous result of a favorite tap, including its ordering revision. */
data class FavoriteToggleResult(
    val isFavorite: Boolean,
    val revision: Long,
)

private const val HEART_EMPTY = 0f
private const val HEART_FULL = 1f
private const val LIKE_DURATION_MS = 1_800
private const val LIKE_FILL_DURATION_MS = 900
private const val OUTLINE_FADE_START_MS = 700
private const val OUTLINE_FADE_DURATION_MS = 300
private const val DROPS_START_MS = 950f
private const val DRAIN_DURATION_MS = 400
private const val WAVE_SEGMENTS = 24
private const val PI_F = 3.14159265f

private val HeartCrimson = Color(0xFFE4083F)
private val HeartPink = Color(0xFFF48FB1)

private enum class HeartMotion {
    IDLE,
    LIKING,
    UNLIKING,
}

/**
 * A reusable favorite button drawn entirely with Compose primitives.
 *
 * [onToggle] returns the new value and its revision synchronously. This lets rapid taps reverse the
 * current animation even when the Room-backed [isFavorite] property has not recomposed yet.
 * The touch target is 48 dp; the larger Canvas is intentionally not clipped to the heart.
 */
@Composable
fun LiquidHeartButton(
    itemId: String,
    isFavorite: Boolean,
    favoriteRevision: Long,
    animationsEnabled: Boolean,
    onToggle: () -> FavoriteToggleResult,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    favoritePending: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val timeline = remember(itemId) {
        Animatable(if (isFavorite) HEART_FULL else HEART_EMPTY)
    }
    var motion by remember(itemId) { mutableStateOf(HeartMotion.IDLE) }
    var initialized by remember(itemId) { mutableStateOf(false) }
    var animationJob by remember(itemId) { mutableStateOf<Job?>(null) }
    var animationGeneration by remember(itemId) { mutableIntStateOf(0) }

    // Start snapshots make an interrupted animation continue from its current visual value.
    var likeStartValue by remember(itemId) { mutableFloatStateOf(HEART_EMPTY) }
    var likeStartFill by remember(itemId) { mutableFloatStateOf(HEART_EMPTY) }
    var likeStartOutline by remember(itemId) { mutableFloatStateOf(1f) }
    var likeStartScale by remember(itemId) { mutableFloatStateOf(1f) }
    var drainStartValue by remember(itemId) { mutableFloatStateOf(HEART_EMPTY) }
    var drainStartFill by remember(itemId) { mutableFloatStateOf(HEART_EMPTY) }
    var drainStartOutline by remember(itemId) { mutableFloatStateOf(1f) }
    var drainStartScale by remember(itemId) { mutableFloatStateOf(1f) }

    var pendingRequestRevision by remember(itemId) { mutableStateOf(0L) }
    var pendingTarget by remember(itemId) { mutableStateOf(isFavorite) }

    fun currentFillValue(): Float = when (motion) {
        HeartMotion.IDLE -> if (timeline.value >= HEART_FULL) HEART_FULL else HEART_EMPTY
        HeartMotion.LIKING -> likeFill(
            timeline.value,
            likeStartValue,
            likeStartFill,
        )
        HeartMotion.UNLIKING -> drainFill(
            timeline.value,
            drainStartValue,
            drainStartFill,
        )
    }

    fun currentOutlineValue(): Float = when (motion) {
        HeartMotion.IDLE -> if (timeline.value >= HEART_FULL) 0f else 1f
        HeartMotion.LIKING -> likeOutline(
            timeline.value,
            likeStartValue,
            likeStartOutline,
        )
        HeartMotion.UNLIKING -> drainOutline(
            timeline.value,
            drainStartValue,
            drainStartOutline,
        )
    }

    fun currentScaleValue(): Float = when (motion) {
        HeartMotion.IDLE -> 1f
        HeartMotion.LIKING -> likeScale(
            timeline.value,
            likeStartValue,
            likeStartScale,
        )
        HeartMotion.UNLIKING -> drainScale(
            timeline.value,
            drainStartValue,
            drainStartScale,
        )
    }

    fun animateTimeline(target: Float, durationMillis: Int, userInitiated: Boolean) {
        animationGeneration += 1
        val generation = animationGeneration
        animationJob?.cancel()
        animationJob = scope.launch {
            if (!animationsEnabled || durationMillis <= 0) {
                timeline.snapTo(target)
            } else {
                timeline.animateTo(
                    targetValue = target,
                    animationSpec = tween(
                        durationMillis = durationMillis,
                        easing = LinearEasing,
                    ),
                )
            }
            currentCoroutineContext().ensureActive()
            if (generation == animationGeneration) {
                motion = HeartMotion.IDLE
                if (userInitiated && target == HEART_FULL) {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                }
            }
        }
    }

    fun startFavoriteAnimation(targetFavorite: Boolean, userInitiated: Boolean) {
        val target = if (targetFavorite) HEART_FULL else HEART_EMPTY
        if ((target == HEART_FULL && timeline.value >= HEART_FULL) ||
            (target == HEART_EMPTY && timeline.value <= HEART_EMPTY)
        ) {
            animateTimeline(target, durationMillis = 0, userInitiated = userInitiated)
            return
        }

        val startValue = timeline.value
        if (targetFavorite) {
            // Capture before changing motion: this is the value at the interruption, not a reset.
            val startFill = currentFillValue()
            val startOutline = currentOutlineValue()
            val startScale = currentScaleValue()
            likeStartValue = startValue
            likeStartFill = startFill
            likeStartOutline = startOutline
            likeStartScale = startScale
            motion = HeartMotion.LIKING
            animateTimeline(HEART_FULL, LIKE_DURATION_MS, userInitiated)
        } else {
            val startFill = currentFillValue()
            val startOutline = currentOutlineValue()
            val startScale = currentScaleValue()
            drainStartValue = startValue
            drainStartFill = startFill
            drainStartOutline = startOutline
            drainStartScale = startScale
            motion = HeartMotion.UNLIKING
            animateTimeline(HEART_EMPTY, DRAIN_DURATION_MS, userInitiated = false)
        }
    }

    DisposableEffect(itemId) {
        onDispose {
            animationGeneration += 1
            animationJob?.cancel()
        }
    }

    LaunchedEffect(itemId, isFavorite, favoriteRevision, favoritePending, animationsEnabled) {
        if (!initialized) {
            // Opening a viewer or changing pages is a state restoration, never a favorite animation.
            initialized = true
            if (pendingRequestRevision == 0L) {
                animateTimeline(
                    target = if (isFavorite) HEART_FULL else HEART_EMPTY,
                    durationMillis = 0,
                    userInitiated = false,
                )
            }
            // A very early tap may already have replaced the initial snap; do not undo it here.
            return@LaunchedEffect
        }

        val requestIsStale = favoriteRevision < pendingRequestRevision
        val requestObserved = pendingRequestRevision > 0L &&
            favoriteRevision == pendingRequestRevision && isFavorite == pendingTarget
        if (requestObserved) {
            pendingRequestRevision = 0L
            if (!animationsEnabled) {
                animateTimeline(
                    target = if (pendingTarget) HEART_FULL else HEART_EMPTY,
                    durationMillis = 0,
                    userInitiated = false,
                )
            }
            // The tap already started (or instantly completed) this animation.
            return@LaunchedEffect
        }

        if (!animationsEnabled) {
            val target = if (requestIsStale) pendingTarget else isFavorite
            animateTimeline(
                target = if (target) HEART_FULL else HEART_EMPTY,
                durationMillis = 0,
                userInitiated = false,
            )
            return@LaunchedEffect
        }
        if (requestIsStale) return@LaunchedEffect
        if (pendingRequestRevision > 0L && favoriteRevision == pendingRequestRevision &&
            favoritePending
        ) {
            // A different value at the same revision is stale only while the write is in flight.
            return@LaunchedEffect
        }

        // A newer revision is a rollback or another screen's Room update; synchronize without a tap.
        pendingRequestRevision = 0L
        val restingFavorite = timeline.value >= HEART_FULL
        val targetMatchesMotion = when (motion) {
            HeartMotion.IDLE -> restingFavorite == isFavorite
            HeartMotion.LIKING -> isFavorite
            HeartMotion.UNLIKING -> !isFavorite
        }
        if (!targetMatchesMotion) {
            startFavoriteAnimation(isFavorite, userInitiated = false)
        }
    }

    // Use the latest tap target for accessibility while an older Room emission is still arriving.
    val displayedFavorite = when {
        pendingRequestRevision == 0L -> isFavorite
        favoriteRevision > pendingRequestRevision -> isFavorite
        else -> pendingTarget
    }
    val label = if (displayedFavorite) {
        stringResource(R.string.remove_from_favorites)
    } else {
        stringResource(R.string.add_to_favorites)
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(
                enabled = enabled,
                onClickLabel = label,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val result = onToggle()
                    pendingTarget = result.isFavorite
                    pendingRequestRevision = result.revision
                    startFavoriteAnimation(result.isFavorite, userInitiated = true)
                },
            )
            .semantics {
                contentDescription = label
                role = Role.Button
            },
    ) {
        Canvas(
            modifier = Modifier
                .requiredSize(64.dp)
                .align(Alignment.Center)
                .drawWithCache {
                    // All paths and droplet specifications are cached until the Canvas size changes.
                    val geometry = HeartGeometry(size)
                    onDrawWithContent {
                        drawContent()
                        val value = timeline.value
                        val fill = when (motion) {
                            HeartMotion.IDLE -> if (value >= HEART_FULL) HEART_FULL else HEART_EMPTY
                            HeartMotion.LIKING -> likeFill(
                                value,
                                likeStartValue,
                                likeStartFill,
                            )
                            HeartMotion.UNLIKING -> drainFill(
                                value,
                                drainStartValue,
                                drainStartFill,
                            )
                        }
                        val outlineAlpha = when (motion) {
                            HeartMotion.IDLE -> if (value >= HEART_FULL) 0f else 1f
                            HeartMotion.LIKING -> likeOutline(
                                value,
                                likeStartValue,
                                likeStartOutline,
                            )
                            HeartMotion.UNLIKING -> drainOutline(
                                value,
                                drainStartValue,
                                drainStartOutline,
                            )
                        }
                        val elapsed = if (motion == HeartMotion.LIKING) {
                            likeElapsed(value, likeStartValue)
                        } else {
                            0f
                        }

                        val heartScale = currentScaleValue()
                        withTransform({
                            scale(heartScale, heartScale, pivot = geometry.center)
                        }) {
                            if (fill > HEART_EMPTY) {
                                if (fill >= HEART_FULL) {
                                    // At full there is no outline and no residual pink wave.
                                    drawPath(geometry.heartPath, HeartCrimson)
                                } else {
                                    // Only the liquid is clipped. Drops and the outline are not.
                                    clipPath(geometry.heartPath) {
                                        val levelY = geometry.liquidLevel(fill)
                                        if (motion == HeartMotion.UNLIKING) {
                                            val fraction = drainFraction(value, drainStartValue)
                                            val drainElapsed = (1f - fraction) * DRAIN_DURATION_MS
                                            updateWavePath(
                                                path = geometry.frontWavePath,
                                                geometry = geometry,
                                                levelY = levelY,
                                                amplitude = geometry.heartSize * 0.025f * fraction,
                                                phase = drainElapsed * 0.02f,
                                            )
                                            drawPath(geometry.frontWavePath, HeartCrimson)
                                        } else {
                                            val amplitude = geometry.heartSize *
                                                (0.004f + 0.04f * (1f - fill))
                                            updateWavePath(
                                                path = geometry.backWavePath,
                                                geometry = geometry,
                                                levelY = levelY - geometry.heartSize * 0.025f,
                                                amplitude = amplitude * 1.15f,
                                                phase = -elapsed * 0.013f + 1.7f,
                                            )
                                            updateWavePath(
                                                path = geometry.frontWavePath,
                                                geometry = geometry,
                                                levelY = levelY,
                                                amplitude = amplitude,
                                                phase = elapsed * 0.018f,
                                            )
                                            // The lighter wave is behind the crimson wave.
                                            drawPath(geometry.backWavePath, HeartPink)
                                            drawPath(geometry.frontWavePath, HeartCrimson)
                                        }
                                    }
                                }
                            }

                            if (outlineAlpha > 0.001f) {
                                // Two strokes keep the transparent empty heart readable on any photo.
                                drawPath(
                                    path = geometry.heartPath,
                                    color = Color.Black.copy(alpha = 0.55f * outlineAlpha),
                                    style = Stroke(width = geometry.outlineWidth * 1.8f),
                                )
                                drawPath(
                                    path = geometry.heartPath,
                                    color = Color.White.copy(alpha = 0.95f * outlineAlpha),
                                    style = Stroke(width = geometry.outlineWidth),
                                )
                            }
                        }

                        if (motion == HeartMotion.LIKING) {
                            var index = 0
                            while (index < geometry.drops.size) {
                                val drop = geometry.drops[index]
                                val localTime = elapsed - DROPS_START_MS - drop.delay
                                if (localTime >= 0f && localTime <= drop.duration) {
                                    val progress = localTime / drop.duration
                                    val travel = geometry.heartSize * (0.08f + 0.32f * progress)
                                    val x = drop.origin.x + drop.direction.x * travel +
                                        drop.drift * geometry.heartSize * sin(PI_F * progress)
                                    val y = drop.origin.y +
                                        drop.direction.y * geometry.heartSize *
                                        (0.08f + 0.18f * progress) +
                                        geometry.heartSize * 0.30f * progress * progress
                                    val radius = drop.radius * (1f - progress)
                                    if (radius > 0f) {
                                        drawCircle(
                                            color = if (drop.pink) HeartPink else HeartCrimson,
                                            radius = radius,
                                            center = Offset(x, y),
                                            alpha = 1f - progress,
                                        )
                                    }
                                }
                                index += 1
                            }
                        }
                    }
                }
        ) {}
    }
}

private fun clamp01(value: Float): Float = value.coerceIn(0f, 1f)

/** Timeline is normalized to the 1.8 second like sequence; drain uses the same Animatable. */
private fun likeElapsed(value: Float, startValue: Float): Float {
    if (startValue >= HEART_FULL) return LIKE_DURATION_MS.toFloat()
    val remaining = (HEART_FULL - startValue).coerceAtLeast(0.0001f)
    return ((value - startValue) / remaining * LIKE_DURATION_MS).coerceIn(
        0f,
        LIKE_DURATION_MS.toFloat(),
    )
}

private fun likeFill(value: Float, startValue: Float, startFill: Float): Float {
    val elapsed = likeElapsed(value, startValue)
    val rise = clamp01(elapsed / LIKE_FILL_DURATION_MS)
    return (startFill + (HEART_FULL - startFill) * rise).coerceIn(0f, HEART_FULL)
}

private fun likeOutline(value: Float, startValue: Float, startOutline: Float): Float {
    val elapsed = likeElapsed(value, startValue)
    val fade = clamp01(
        (elapsed - OUTLINE_FADE_START_MS) / OUTLINE_FADE_DURATION_MS,
    )
    return (startOutline * (1f - fade)).coerceIn(0f, 1f)
}

private fun likeScale(value: Float, startValue: Float, startScale: Float): Float {
    val elapsed = likeElapsed(value, startValue)
    val swell = if (elapsed >= OUTLINE_FADE_START_MS &&
        elapsed <= OUTLINE_FADE_START_MS + OUTLINE_FADE_DURATION_MS
    ) {
        val progress = (elapsed - OUTLINE_FADE_START_MS) / OUTLINE_FADE_DURATION_MS
        1f + 0.08f * sin(PI_F * progress)
    } else {
        1f
    }
    // Also smooth a re-like interrupted during a drain.
    return startScale + (swell - startScale) * clamp01(elapsed / OUTLINE_FADE_START_MS)
}

private fun drainFraction(value: Float, startValue: Float): Float =
    if (startValue <= HEART_EMPTY) HEART_EMPTY else (value / startValue).coerceIn(0f, 1f)

private fun drainFill(value: Float, startValue: Float, startFill: Float): Float =
    (startFill * drainFraction(value, startValue)).coerceIn(0f, HEART_FULL)

private fun drainOutline(value: Float, startValue: Float, startOutline: Float): Float {
    val remaining = drainFraction(value, startValue)
    return (startOutline + (1f - startOutline) * (1f - remaining)).coerceIn(0f, 1f)
}

private fun drainScale(value: Float, startValue: Float, startScale: Float): Float {
    val remaining = drainFraction(value, startValue)
    return 1f + (startScale - 1f) * remaining
}

private class DropSpec(
    val origin: Offset,
    val direction: Offset,
    val radius: Float,
    val delay: Float,
    val duration: Float,
    val drift: Float,
    val pink: Boolean,
)

/** Cached geometry; no Path or DropSpec is allocated in the frame draw lambda. */
private class HeartGeometry(size: Size) {
    val heartPath = Path()
    val backWavePath = Path()
    val frontWavePath = Path()
    val heartSize: Float = minOf(size.width, size.height) * 0.58f
    val outlineWidth: Float = heartSize * 0.035f
    val center: Offset = Offset(size.width / 2f, size.height / 2f)
    private val left = (size.width - heartSize) / 2f
    private val top = (size.height - heartSize) / 2f
    val waveLeft: Float = left - heartSize * 0.15f
    val waveRight: Float = left + heartSize * 1.15f
    val waveBottom: Float = top + heartSize * 1.15f
    private val heartTop: Float = top
    private val heartBottom: Float = top + heartSize * 0.95f
    val drops: Array<DropSpec>

    init {
        fun x(normalized: Float): Float = left + normalized / 100f * heartSize
        fun y(normalized: Float): Float = top + normalized / 100f * heartSize

        heartPath.apply {
            moveTo(x(50f), y(95f))
            cubicTo(x(40f), y(85f), x(5f), y(60f), x(5f), y(30f))
            cubicTo(x(5f), y(5f), x(30f), y(0f), x(50f), y(22f))
            cubicTo(x(70f), y(0f), x(95f), y(5f), x(95f), y(30f))
            cubicTo(x(95f), y(60f), x(60f), y(85f), x(50f), y(95f))
            close()
        }

        drops = Array(7) { index ->
            val origin = when (index) {
                0 -> Offset(x(18f), y(29f))
                1 -> Offset(x(29f), y(12f))
                2 -> Offset(x(42f), y(20f))
                3 -> Offset(x(58f), y(20f))
                4 -> Offset(x(71f), y(12f))
                5 -> Offset(x(82f), y(29f))
                else -> Offset(x(50f), y(23f))
            }
            val direction = when (index) {
                0 -> Offset(-1f, -0.65f)
                1 -> Offset(-0.65f, -1f)
                2 -> Offset(-0.25f, -1f)
                3 -> Offset(0.25f, -1f)
                4 -> Offset(0.65f, -1f)
                5 -> Offset(1f, -0.65f)
                else -> Offset(0f, -1f)
            }
            val radius = when (index) {
                0 -> 0.085f
                1 -> 0.060f
                2 -> 0.100f
                3 -> 0.070f
                4 -> 0.090f
                5 -> 0.055f
                else -> 0.075f
            }
            val delay = when (index) {
                0 -> 0f
                1 -> 60f
                2 -> 120f
                3 -> 30f
                4 -> 90f
                5 -> 110f
                else -> 45f
            }
            val duration = when (index) {
                0 -> 520f
                1 -> 580f
                2 -> 630f
                3 -> 550f
                4 -> 600f
                5 -> 570f
                else -> 540f
            }
            DropSpec(
                origin = origin,
                direction = direction,
                radius = heartSize * radius,
                delay = delay,
                duration = duration,
                drift = (index - 3) * 0.008f,
                pink = index % 2 == 0,
            )
        }
    }

    fun liquidLevel(fill: Float): Float =
        heartBottom - fill * (heartBottom - heartTop + heartSize * 0.12f)
}

private fun waveCrest(
    x: Float,
    geometry: HeartGeometry,
    levelY: Float,
    amplitude: Float,
    phase: Float,
): Float {
    val normalizedX = (x - geometry.waveLeft) / geometry.heartSize
    return levelY + amplitude * sin(normalizedX * 2.4f + phase)
}

/** Reuses the supplied Path; the wave is a closed shape below its moving crest. */
private fun updateWavePath(
    path: Path,
    geometry: HeartGeometry,
    levelY: Float,
    amplitude: Float,
    phase: Float,
) {
    path.reset()
    path.moveTo(
        geometry.waveLeft,
        waveCrest(geometry.waveLeft, geometry, levelY, amplitude, phase),
    )
    var index = 1
    while (index <= WAVE_SEGMENTS) {
        val fraction = index.toFloat() / WAVE_SEGMENTS
        val x = geometry.waveLeft +
            (geometry.waveRight - geometry.waveLeft) * fraction
        path.lineTo(x, waveCrest(x, geometry, levelY, amplitude, phase))
        index += 1
    }
    path.lineTo(geometry.waveRight, geometry.waveBottom)
    path.lineTo(geometry.waveLeft, geometry.waveBottom)
    path.close()
}
```

## Exact changes to existing files

The following is the complete unified diff for the three pre-existing files changed by this task. The new file is reproduced verbatim above.

```diff
diff --git a/feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt b/feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt
index f211b3a..4abeaaf 100644
--- a/feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt
+++ b/feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt
@@ -9,8 +9,12 @@ import androidx.compose.foundation.background
 import androidx.compose.foundation.gestures.awaitEachGesture
 import androidx.compose.foundation.gestures.awaitFirstDown
 import androidx.compose.foundation.layout.Box
+import androidx.compose.foundation.layout.Row
+import androidx.compose.foundation.layout.Spacer
 import androidx.compose.foundation.layout.fillMaxSize
+import androidx.compose.foundation.layout.fillMaxWidth
 import androidx.compose.foundation.layout.padding
+import androidx.compose.foundation.layout.size
 import androidx.compose.material.icons.Icons
 import androidx.compose.material.icons.filled.ArrowBack
 import androidx.compose.material.icons.filled.Edit
@@ -20,6 +24,7 @@ import androidx.compose.material3.ExperimentalMaterial3Api
 import androidx.compose.material3.Icon
 import androidx.compose.material3.IconButton
 import androidx.compose.material3.MaterialTheme
+import androidx.compose.material3.Snackbar
 import androidx.compose.material3.Text
 import androidx.compose.material3.TopAppBar
 import androidx.compose.material3.TopAppBarDefaults
@@ -40,6 +45,7 @@ import androidx.compose.ui.hapticfeedback.HapticFeedbackType
 import androidx.compose.ui.input.pointer.pointerInput
 import androidx.compose.ui.platform.LocalHapticFeedback
 import androidx.compose.ui.res.stringResource
+import androidx.compose.ui.text.style.TextOverflow
 import androidx.compose.ui.unit.dp
 import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
 import androidx.lifecycle.compose.collectAsStateWithLifecycle
@@ -172,6 +178,19 @@ fun DetailScreen(
         onCurrentItemChanged(currentItem)
     }
     val ambientColor = rememberAmbientColor(currentItem)
+    val titleItem = currentItem?.takeIf { !it.isPlaceholder }
+    // Do not toggle an initialItem before Room has supplied its matching full entity. The
+    // optimistic override is applied to that entity by DetailViewModel as soon as it arrives.
+    val heartItem = state.item?.takeIf { it.id == mediaId && !it.isPlaceholder }
+        ?: state.items.firstOrNull { it.id == mediaId && !it.isPlaceholder }
+    val viewerTitle = if (ambientMode) {
+        stringResource(R.string.ambient_frame_title)
+    } else {
+        titleItem?.let { item ->
+            val title = item.caption.ifBlank { item.fileName }
+            if (title.isBlank()) photoDateLabel(item) else "$title  •  ${photoDateLabel(item)}"
+        } ?: stringResource(R.string.detail_title)
+    }
 
     val requestBack: (Boolean) -> Unit = { sharedElement ->
         infoVisible = false
@@ -310,15 +329,39 @@ fun DetailScreen(
                         .align(Alignment.TopCenter)
                         .alpha((1f - dismissState.progress.value).coerceIn(0f, 1f)),
                     title = {
-                        Text(
-                            text = if (ambientMode) {
-                                stringResource(R.string.ambient_frame_title)
-                            } else {
-                                currentItem?.takeIf { !it.isPlaceholder }?.let(::photoDateLabel)
-                                    ?: stringResource(R.string.detail_title)
-                            },
-                            color = Color.White,
-                        )
+                        Row(
+                            modifier = Modifier.fillMaxWidth(),
+                            verticalAlignment = Alignment.CenterVertically,
+                        ) {
+                            Text(
+                                text = viewerTitle,
+                                color = Color.White,
+                                maxLines = 1,
+                                overflow = TextOverflow.Ellipsis,
+                                modifier = Modifier.weight(1f),
+                            )
+                            if (!ambientMode) {
+                                if (heartItem != null) {
+                                    LiquidHeartButton(
+                                        itemId = heartItem.id,
+                                        isFavorite = heartItem.isFavorite,
+                                        favoriteRevision = state.favoriteRevision,
+                                        favoritePending = heartItem.id in state.favoritePendingIds,
+                                        animationsEnabled = animationsEnabled,
+                                        enabled = downloadsEnabled,
+                                        onToggle = {
+                                            viewModel.toggleFavorite(
+                                                heartItem.id,
+                                                heartItem.isFavorite,
+                                            )
+                                        },
+                                    )
+                                } else {
+                                    // Keep the action space stable without animating a placeholder.
+                                    Spacer(modifier = Modifier.size(48.dp))
+                                }
+                            }
+                        }
                     },
                     navigationIcon = {
                         IconButton(onClick = { requestBack(true) }, enabled = downloadsEnabled) {
@@ -368,6 +411,16 @@ fun DetailScreen(
                     ),
                 )
 
+                if (state.favoriteSaveError) {
+                    Snackbar(
+                        modifier = Modifier
+                            .align(Alignment.BottomCenter)
+                            .padding(16.dp),
+                    ) {
+                        Text(stringResource(R.string.favorite_save_error))
+                    }
+                }
+
                 if (!state.isOnline) {
                     OfflineBanner(
                         title = stringResource(R.string.offline_title),
diff --git a/feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt b/feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt
index 5ca0bac..e8ae9c6 100644
--- a/feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt
+++ b/feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt
@@ -12,6 +12,8 @@ import com.mygallery.core.timeline.toPlaceholderMedia
 import com.mygallery.core.viewer.viewerWindow
 import com.mygallery.data.repository.GalleryRepository
 import dagger.hilt.android.lifecycle.HiltViewModel
+import kotlinx.coroutines.CancellationException
+import kotlinx.coroutines.channels.Channel
 import kotlinx.coroutines.flow.MutableStateFlow
 import kotlinx.coroutines.flow.SharingStarted
 import kotlinx.coroutines.flow.StateFlow
@@ -21,7 +23,10 @@ import kotlinx.coroutines.flow.distinctUntilChanged
 import kotlinx.coroutines.flow.flatMapLatest
 import kotlinx.coroutines.flow.flowOf
 import kotlinx.coroutines.flow.map
+import kotlinx.coroutines.flow.onEach
 import kotlinx.coroutines.flow.stateIn
+import kotlinx.coroutines.flow.update
+import kotlinx.coroutines.launch
 import javax.inject.Inject
 
 data class DetailUiState(
@@ -35,6 +40,12 @@ data class DetailUiState(
     val isLoading: Boolean = true,
     val errorMessage: String? = null,
     val isOnline: Boolean = true,
+    /** Monotonically increasing revision used to ignore stale optimistic favorite emissions. */
+    val favoriteRevision: Long = 0L,
+    /** A separate action error must not replace the full-screen photo with a loading error. */
+    val favoriteSaveError: Boolean = false,
+    /** Ids with an optimistic write still in flight; used to reject stale Room emissions. */
+    val favoritePendingIds: Set<String> = emptySet(),
 )
 
 private data class ItemAccessIds(
@@ -52,6 +63,20 @@ private data class DetailRequest(
     val accessIds: ItemAccessIds?,
 )
 
+private data class FavoriteOverride(
+    val value: Boolean,
+    val revision: Long,
+    val pending: Boolean,
+    /** Room has already emitted this value while the write was still running. */
+    val roomConfirmed: Boolean = false,
+)
+
+private data class FavoriteWrite(
+    val id: String,
+    val value: Boolean,
+    val revision: Long,
+)
+
 @HiltViewModel
 class DetailViewModel @Inject constructor(
     private val repository: GalleryRepository,
@@ -88,7 +113,7 @@ class DetailViewModel @Inject constructor(
         initialValue = null,
     )
 
-    val uiState = combine(
+    private val roomUiState = combine(
         selectedMediaId,
         timelineMetadata,
         sequenceOverride,
@@ -161,6 +186,8 @@ class DetailViewModel @Inject constructor(
                     ?: "Unable to read the local photo index.",
             ),
         )
+    }.onEach { room ->
+        onRoomFavorites(room)
     }.combine(networkMonitor.isOnline) { state, online ->
         state.copy(isOnline = online)
     }.stateIn(
@@ -169,7 +196,142 @@ class DetailViewModel @Inject constructor(
         initialValue = DetailUiState(),
     )
 
+    private val favoriteOverrides = MutableStateFlow<Map<String, FavoriteOverride>>(emptyMap())
+    private val favoriteRevision = MutableStateFlow(0L)
+    private val favoriteSaveError = MutableStateFlow(false)
+    private val favoriteWrites = Channel<FavoriteWrite>(Channel.UNLIMITED)
+    private val confirmedFavorites = mutableMapOf<String, Boolean>()
+
+    /** Room remains authoritative; overrides only make a tap visible before its write finishes. */
+    val uiState = combine(
+        roomUiState,
+        favoriteOverrides,
+        favoriteRevision,
+        favoriteSaveError,
+    ) { room, overrides, revision, saveError ->
+        fun withFavorite(item: MediaItem): MediaItem {
+            val override = overrides[item.id] ?: return item
+            return item.copy(isFavorite = override.value)
+        }
+
+        room.copy(
+            item = room.item?.let { withFavorite(it) },
+            items = room.items.map { withFavorite(it) },
+            favoriteRevision = revision,
+            favoriteSaveError = saveError,
+            favoritePendingIds = overrides.filterValues { it.pending }.keys,
+        )
+    }.stateIn(
+        scope = viewModelScope,
+        started = SharingStarted.WhileSubscribed(5_000),
+        initialValue = DetailUiState(),
+    )
+
+    private fun onRoomFavorites(room: DetailUiState) {
+        val stored = (room.items + listOfNotNull(room.item))
+            .filter { !it.isPlaceholder }
+            .associate { it.id to it.isFavorite }
+
+        // A pending override wins over an older Room emission. A settled override waits for
+        // its matching value (or a newer value after Room has confirmed it) before Room resumes.
+        favoriteOverrides.update { overrides ->
+            overrides.mapNotNull { (id, override) ->
+                val roomValue = stored[id] ?: return@mapNotNull override
+                when {
+                    roomValue == override.value && override.pending &&
+                        !override.roomConfirmed -> override.copy(roomConfirmed = true)
+                    roomValue == override.value && !override.pending -> null
+                    !override.pending && override.roomConfirmed -> null
+                    else -> override
+                }
+            }.toMap()
+        }
+        stored.forEach { (id, value) ->
+            val override = favoriteOverrides.value[id]
+            if (override == null || override.value == value) {
+                confirmedFavorites[id] = value
+            }
+        }
+    }
+
+    private fun roomFavorite(id: String): Boolean? {
+        val state = roomUiState.value
+        return state.items.firstOrNull { it.id == id && !it.isPlaceholder }?.isFavorite
+            ?: state.item?.takeIf { it.id == id && !it.isPlaceholder }?.isFavorite
+    }
+
+    init {
+        // One ordered writer per DetailViewModel prevents rapid taps from reaching Room out of order.
+        viewModelScope.launch {
+            for (write in favoriteWrites) {
+                try {
+                    repository.setFavorite(write.id, write.value)
+                    confirmedFavorites[write.id] = write.value
+                    val roomHasTarget = roomFavorite(write.id) == write.value
+                    favoriteOverrides.update { overrides ->
+                        val current = overrides[write.id] ?: return@update overrides
+                        if (current.revision != write.revision) {
+                            overrides
+                        } else if (current.roomConfirmed || roomHasTarget) {
+                            overrides - write.id
+                        } else {
+                            overrides + (write.id to current.copy(pending = false))
+                        }
+                    }
+                } catch (error: CancellationException) {
+                    throw error
+                } catch (_: Exception) {
+                    val current = favoriteOverrides.value[write.id]
+                    if (current?.revision == write.revision) {
+                        // Restore the last confirmed value, not merely the inverse of this tap.
+                        val restored = confirmedFavorites[write.id] ?: !write.value
+                        val revision = favoriteRevision.value + 1L
+                        favoriteOverrides.update { overrides ->
+                            val latest = overrides[write.id] ?: return@update overrides
+                            if (latest.revision != write.revision) {
+                                overrides
+                            } else {
+                                overrides + (
+                                    write.id to FavoriteOverride(
+                                        value = restored,
+                                        revision = revision,
+                                        pending = false,
+                                        roomConfirmed = roomFavorite(write.id) == restored,
+                                    )
+                                )
+                            }
+                        }
+                        favoriteRevision.value = revision
+                        favoriteSaveError.value = true
+                    }
+                }
+            }
+        }
+    }
+
+    /**
+     * Applies the optimistic value synchronously and returns it with its revision for the heart.
+     * The actual persistence still happens only through [GalleryRepository.setFavorite].
+     */
+    fun toggleFavorite(id: String, fallbackFavorite: Boolean? = null): FavoriteToggleResult {
+        val current = favoriteOverrides.value[id]?.value
+            ?: roomFavorite(id)
+            ?: confirmedFavorites[id]
+            ?: fallbackFavorite
+            ?: return FavoriteToggleResult(false, favoriteRevision.value)
+        val target = !current
+        val revision = favoriteRevision.value + 1L
+        favoriteOverrides.update {
+            it + (id to FavoriteOverride(target, revision, pending = true))
+        }
+        favoriteRevision.value = revision
+        favoriteSaveError.value = false
+        favoriteWrites.trySend(FavoriteWrite(id, target, revision))
+        return FavoriteToggleResult(target, revision)
+    }
+
     fun load(mediaId: String, sequence: List<String>? = null, includeLocked: Boolean = false) {
+        favoriteSaveError.value = false
         this.includeLocked.value = includeLocked
         if (sequence != null) sequenceOverride.value = sequence
         if (selectedMediaId.value != mediaId) selectedMediaId.value = mediaId
diff --git a/feature/src/main/res/values/strings.xml b/feature/src/main/res/values/strings.xml
index b1b7a57..a867d2f 100644
--- a/feature/src/main/res/values/strings.xml
+++ b/feature/src/main/res/values/strings.xml
@@ -48,6 +48,9 @@
     <string name="offline_title">You’re offline</string>
     <string name="offline_message">Showing photos saved on this device.</string>
     <string name="detail_title">Photo</string>
+    <string name="add_to_favorites">Add to favorites</string>
+    <string name="remove_from_favorites">Remove from favorites</string>
+    <string name="favorite_save_error">Couldn’t save favorite. Your previous choice was restored.</string>
     <string name="back">Back</string>
     <string name="detail_not_found_title">Photo not found</string>
     <string name="detail_not_found_message">This photo is not in the local index.</string>
```

## Phone testing checklist

Use a debug build on a physical phone. Keep the selection menu and Favorites destination open in separate checks so Room synchronization can be observed directly.

### Layout, accessibility, and themes

- [ ] Open a photo and confirm the heart is beside its title/date, with a 48 dp touch target and no overlap with Back, Edit, or Info.
- [ ] With TalkBack enabled, hear exactly **Add to favorites** for an empty heart and **Remove from favorites** for a filled heart.
- [ ] Repeat on a light photo, a dark photo, and a pure-black photo. The empty center stays transparent and the dual-tone outline remains visible.
- [ ] Use a very long caption and a very long filename. The title/date ellipsizes on one line and the heart remains reachable on a narrow screen.
- [ ] Repeat the narrow-screen check with a large system font size.

### Like and unlike motion

- [ ] Tap an empty heart. The first light haptic occurs on tap; the save is started immediately, not after the animation.
- [ ] From 0–900 ms, crimson liquid rises from the bottom tip to the top and stays clipped inside the heart. A lighter-pink wave travels behind the crimson wave; the waves move in opposite directions/phases and flatten as the fill completes.
- [ ] From 700–1000 ms, the outline fades and the heart swells to approximately 1.08 before settling at 1.0.
- [ ] From 950–1700 ms, seven differently sized round drops leave the top curves, fan outward, fall slightly, shrink, and disappear. They are not clipped by the heart path.
- [ ] A second confirmation haptic occurs when the heart becomes full. The final heart is solid `#E4083F`, with no visible outline or pink residue.
- [ ] Tap a full heart. Over about 400 ms the liquid drains to the bottom with one gentle wave, the outline returns, and no drops appear.

### Interruptions and persistence

- [ ] Tap again during the 0–900 ms fill. The drain reverses from the current liquid level without jumping to empty or restarting from zero.
- [ ] Tap again during the drain. The like reverses from the current level; no stale droplets or duplicate full haptic appear.
- [ ] Make five or more rapid taps. Every tap produces the intended ordered repository write, the final heart matches the last tap, and TalkBack labels do not get stuck on an intermediate value.
- [ ] Swipe to another photo during a fill. The new photo immediately shows its stored state without a like/drain animation or droplets from the old photo.
- [ ] Swipe back to the first photo. It shows the persisted favorite state; swipe, zoom, double-tap, and dismiss gestures still behave as before.
- [ ] Leave the viewer with Back or Home while a fill is running. Return after the write finishes; the stored state is correct and no stale animation or haptic appears.
- [ ] Force-stop and reopen the app. The favorite remains in Room and agrees with the selection menu and Favorites screen.

### Synchronization and failure

- [ ] Change the same photo to favorite/unfavorite from the selection menu. The viewer updates to the Room value without reopening it.
- [ ] Add and remove the photo from the Favorites screen. The viewer and selection menu remain synchronized after returning.
- [ ] In a test build, make `GalleryRepository.setFavorite` throw for the latest write. The optimistic value rolls back to the last confirmed Room value and a snackbar says the favorite could not be saved; the photo viewer remains open.
- [ ] Repeat the failure test after a rapid second tap. An older failed write must not overwrite a newer intended value.

### Loading and system animation settings

- [ ] Open a photo while its full entity/image is still loading. No placeholder heart animation occurs; when the Room-backed photo arrives, the stored state appears immediately.
- [ ] Turn off system animator duration scale (Android animator duration scale 0). Tapping switches immediately to the requested state with no liquid sequence or droplets, while the tap still saves.
- [ ] Turn animations back on and repeat the normal motion checks.
- [ ] Confirm Edit, Info, download behavior, and the existing viewer gestures were not changed by this feature.

## Validation performed

- Kotlin/Wasm syntax parsing passed for `LiquidHeartButton.kt`, `DetailViewModel.kt`, and `DetailScreen.kt` using `kotlin-parser@0.0.13`.
- `git diff --check` passed, and `strings.xml` parsed successfully with both favorite labels verified verbatim.
- No Android/Gradle build, APK installation, or device Logcat validation was run. The wrapper distribution download failed with an SSL handshake error, and this sandbox has no configured Android SDK. Syntax parsing is not a substitute for compilation or device testing.

## Scope

`PhotoViewer.kt`, the Room DAO/entity code, `GalleryRepository` implementation, sync, and download code were not modified. The only persistence call added by this feature is `GalleryRepository.setFavorite` in `DetailViewModel`.

