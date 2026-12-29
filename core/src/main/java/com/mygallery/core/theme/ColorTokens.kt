package com.mygallery.core.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** Named palette values shared by all three themes. */
object ColorTokens {
    val GalleryPrimary = Color(0xFF00646B)
    val GalleryPrimaryDark = Color(0xFF80D4D0)
    val LightSurface = Color(0xFFFFFBFE)
    val LightOnSurface = Color(0xFF1C1B1F)
    val LightSurfaceVariant = Color(0xFFE7E0EC)
    val LightOnSurfaceVariant = Color(0xFF49454F)
    val DarkSurface = Color(0xFF141218)
    val DarkOnSurface = Color(0xFFE6E0E9)
    val DarkSurfaceVariant = Color(0xFF49454F)
    val DarkOnSurfaceVariant = Color(0xFFCAC4D0)
    val PureBlack = Color(0xFF000000)
    val PureBlackSurfaceVariant = Color(0xFF121212)
    val PureBlackOnSurfaceVariant = Color(0xFFCAC4D0)
}

val LightColorScheme: ColorScheme = lightColorScheme(
    primary = ColorTokens.GalleryPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA6F4F1),
    onPrimaryContainer = Color(0xFF002022),
    secondary = Color(0xFF505F71),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2E5F5),
    onSecondaryContainer = Color(0xFF0D1D27),
    tertiary = Color(0xFF6B5778),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF4D8FF),
    onTertiaryContainer = Color(0xFF281434),
    background = ColorTokens.LightSurface,
    onBackground = ColorTokens.LightOnSurface,
    surface = ColorTokens.LightSurface,
    onSurface = ColorTokens.LightOnSurface,
    surfaceVariant = ColorTokens.LightSurfaceVariant,
    onSurfaceVariant = ColorTokens.LightOnSurfaceVariant,
    surfaceTint = ColorTokens.GalleryPrimary,
    inverseSurface = ColorTokens.DarkSurface,
    inverseOnSurface = Color(0xFFF4EFF4),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0),
    scrim = Color.Black,
)

val DarkColorScheme: ColorScheme = darkColorScheme(
    primary = ColorTokens.GalleryPrimaryDark,
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00595B),
    onPrimaryContainer = Color(0xFFA6F4F1),
    secondary = Color(0xFFB6CCDD),
    onSecondary = Color(0xFF233442),
    secondaryContainer = Color(0xFF394B58),
    onSecondaryContainer = Color(0xFFD2E5F5),
    tertiary = Color(0xFFD7BDE5),
    onTertiary = Color(0xFF3E264B),
    tertiaryContainer = Color(0xFF533D60),
    onTertiaryContainer = Color(0xFFF4D8FF),
    background = ColorTokens.DarkSurface,
    onBackground = ColorTokens.DarkOnSurface,
    surface = ColorTokens.DarkSurface,
    onSurface = ColorTokens.DarkOnSurface,
    surfaceVariant = ColorTokens.DarkSurfaceVariant,
    onSurfaceVariant = ColorTokens.DarkOnSurfaceVariant,
    surfaceTint = ColorTokens.GalleryPrimaryDark,
    inverseSurface = ColorTokens.LightSurface,
    inverseOnSurface = ColorTokens.LightOnSurface,
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
    scrim = Color.Black,
)

/** AMOLED theme: large surfaces are exactly #000000, not merely a dark gray. */
val PureBlackColorScheme: ColorScheme = darkColorScheme(
    primary = ColorTokens.GalleryPrimaryDark,
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00595B),
    onPrimaryContainer = Color(0xFFA6F4F1),
    secondary = Color(0xFFB6CCDD),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF202020),
    onSecondaryContainer = Color(0xFFD2E5F5),
    tertiary = Color(0xFFD7BDE5),
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF302038),
    onTertiaryContainer = Color(0xFFF4D8FF),
    background = ColorTokens.PureBlack,
    onBackground = Color.White,
    surface = ColorTokens.PureBlack,
    onSurface = Color.White,
    surfaceVariant = ColorTokens.PureBlackSurfaceVariant,
    onSurfaceVariant = ColorTokens.PureBlackOnSurfaceVariant,
    surfaceTint = ColorTokens.GalleryPrimaryDark,
    inverseSurface = Color.White,
    inverseOnSurface = Color.Black,
    error = Color(0xFFF2B8B5),
    onError = Color.Black,
    errorContainer = Color(0xFF5F1714),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF3A3A3A),
    scrim = Color.Black,
)
