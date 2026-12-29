package com.mygallery.core.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** WCAG relative contrast for the opaque colors used by the gallery themes. */
fun contrastRatio(foreground: Color, background: Color): Float {
    val backgroundChannels = compositeOverWhite(background)
    val foregroundChannels = composite(foreground, backgroundChannels)
    val foregroundLuminance = relativeLuminance(foregroundChannels)
    val backgroundLuminance = relativeLuminance(backgroundChannels)
    val lighter = maxOf(foregroundLuminance, backgroundLuminance)
    val darker = minOf(foregroundLuminance, backgroundLuminance)
    return (lighter + 0.05f) / (darker + 0.05f)
}

fun hasAccessibleTextContrast(foreground: Color, background: Color): Boolean =
    contrastRatio(foreground, background) >= 4.5f

private fun compositeOverWhite(color: Color): FloatArray = composite(color, floatArrayOf(1f, 1f, 1f))

private fun composite(foreground: Color, background: FloatArray): FloatArray {
    val alpha = foreground.alpha.coerceIn(0f, 1f)
    return floatArrayOf(
        foreground.red * alpha + background[0] * (1f - alpha),
        foreground.green * alpha + background[1] * (1f - alpha),
        foreground.blue * alpha + background[2] * (1f - alpha),
    )
}

private fun relativeLuminance(channels: FloatArray): Float {
    val linear = channels.map { channel ->
        val value = channel.coerceIn(0f, 1f)
        if (value <= 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * linear[0] + 0.7152f * linear[1] + 0.0722f * linear[2]
}
