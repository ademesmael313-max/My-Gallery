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
import androidx.compose.ui.graphics.drawscope.withTransform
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
