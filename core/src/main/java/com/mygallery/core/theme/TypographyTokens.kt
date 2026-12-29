package com.mygallery.core.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun type(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    letterSpacing: Float = 0f,
): TextStyle = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)

/** Material 3 type scale, kept as tokens so screens do not define local styles. */
val GalleryTypography: Typography = Typography(
    displayLarge = type(57, 64),
    displayMedium = type(45, 52),
    displaySmall = type(36, 44),
    headlineLarge = type(32, 40),
    headlineMedium = type(28, 36),
    headlineSmall = type(24, 32),
    titleLarge = type(22, 28, FontWeight.Medium),
    titleMedium = type(16, 24, FontWeight.Medium, 0.15f),
    titleSmall = type(14, 20, FontWeight.Medium, 0.1f),
    bodyLarge = type(16, 24, letterSpacing = 0.5f),
    bodyMedium = type(14, 20, letterSpacing = 0.25f),
    bodySmall = type(12, 16, letterSpacing = 0.4f),
    labelLarge = type(14, 20, FontWeight.Medium, 0.1f),
    labelMedium = type(12, 16, FontWeight.Medium, 0.5f),
    labelSmall = type(11, 16, FontWeight.Medium, 0.5f),
)
