package com.mygallery.core.theme

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/** Shared motion values; frame constants document the 60/120 fps design targets. */
object MotionTokens {
    const val FRAME_60_HZ_NANOS = 16_666_667L
    const val FRAME_120_HZ_NANOS = 8_333_333L

    const val FAST_DURATION_MS = 120
    const val MEDIUM_DURATION_MS = 240
    const val LONG_DURATION_MS = 400

    val fastOutSlowIn: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    val standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    val fastTween: AnimationSpec<Float> = tween<Float>(
        durationMillis = FAST_DURATION_MS,
        easing = fastOutSlowIn,
    )
    val mediumTween: AnimationSpec<Float> = tween<Float>(
        durationMillis = MEDIUM_DURATION_MS,
        easing = standard,
    )
    val longTween: AnimationSpec<Float> = tween<Float>(
        durationMillis = LONG_DURATION_MS,
        easing = emphasized,
    )

    val defaultSpring: SpringSpec<Float> = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium,
    )
    val sharedElementSpring: SpringSpec<Float> = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )
}
