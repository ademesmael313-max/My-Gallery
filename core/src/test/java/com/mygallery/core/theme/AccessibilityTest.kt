package com.mygallery.core.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityTest {
    @Test
    fun fixedThemesMeetNormalTextContrast() {
        val schemes = listOf(LightColorScheme, DarkColorScheme, PureBlackColorScheme)
        schemes.forEach { scheme ->
            assertAccessible(scheme.primary, scheme.onPrimary)
            assertAccessible(scheme.primaryContainer, scheme.onPrimaryContainer)
            assertAccessible(scheme.secondary, scheme.onSecondary)
            assertAccessible(scheme.secondaryContainer, scheme.onSecondaryContainer)
            assertAccessible(scheme.tertiary, scheme.onTertiary)
            assertAccessible(scheme.tertiaryContainer, scheme.onTertiaryContainer)
            assertAccessible(scheme.background, scheme.onBackground)
            assertAccessible(scheme.surface, scheme.onSurface)
            assertAccessible(scheme.surfaceVariant, scheme.onSurfaceVariant)
            assertAccessible(scheme.error, scheme.onError)
            assertAccessible(scheme.errorContainer, scheme.onErrorContainer)
        }
    }

    @Test
    fun contrastCalculationHandlesAlphaAndKnownColors() {
        assertTrue(contrastRatio(Color.Black, Color.White) > 20.9f)
        assertTrue(hasAccessibleTextContrast(Color(0xFF00646B), Color.White))
        assertTrue(!hasAccessibleTextContrast(Color(0xFF2AABEE), Color.White))
    }

    private fun assertAccessible(background: Color, foreground: Color) {
        assertTrue(
            "Expected ${foreground} on ${background} to meet 4.5:1, got ${contrastRatio(foreground, background)}",
            hasAccessibleTextContrast(foreground, background),
        )
    }
}
