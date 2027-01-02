package com.mygallery.feature.ui.detail

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Job
import java.util.concurrent.CopyOnWriteArraySet

/** Shared by touch dismissal and predictive back so either can interrupt the other. */
class ViewerDismissState {
    val progress = Animatable(0f)
    var animationJob: Job? = null
    private val contentAnimationJobs = CopyOnWriteArraySet<Job>()

    fun trackContentJob(job: Job) {
        contentAnimationJobs += job
        job.invokeOnCompletion { contentAnimationJobs.remove(job) }
    }

    fun cancelContentAnimations() {
        contentAnimationJobs.forEach { it.cancel() }
        contentAnimationJobs.clear()
    }

    fun cancelAnimation() {
        animationJob?.cancel()
        animationJob = null
        cancelContentAnimations()
    }
}

/** True when both the system animator and Compose motion duration scales allow motion. */
@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val composeScale = scope.coroutineContext[MotionDurationScale]?.scaleFactor
    var enabled by remember { mutableStateOf(readAnimationsEnabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = readAnimationsEnabled(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(uri, false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    val composeAnimationsEnabled = composeScale?.let { it > 0f } ?: true
    return enabled && composeAnimationsEnabled
}

private fun readAnimationsEnabled(context: Context): Boolean = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) != 0f
} catch (_: Exception) {
    true
}

fun floatMotionSpec(
    animationsEnabled: Boolean,
    dampingRatio: Float = Spring.DampingRatioNoBouncy,
    stiffness: Float = Spring.StiffnessMedium,
): FiniteAnimationSpec<Float> = if (animationsEnabled) {
    spring(dampingRatio = dampingRatio, stiffness = stiffness)
} else {
    tween(durationMillis = 0)
}

fun sharedBoundsMotionSpec(animationsEnabled: Boolean): FiniteAnimationSpec<Rect> = if (animationsEnabled) {
    spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessLow,
    )
} else {
    tween(durationMillis = 0)
}

fun colorMotionSpec(animationsEnabled: Boolean): FiniteAnimationSpec<Color> = if (animationsEnabled) {
    spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )
} else {
    tween(durationMillis = 0)
}
