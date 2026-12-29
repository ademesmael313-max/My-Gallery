package com.mygallery.feature.ui.security

/** Pure policy kept separate from Android prompt code so its security boundaries are testable. */
internal object AppLockPolicy {
    fun canShowContent(enabled: Boolean, locked: Boolean, foreground: Boolean): Boolean =
        foreground && (!enabled || !locked)

    fun authenticationResultUnlocks(enabled: Boolean, locked: Boolean, foreground: Boolean): Boolean =
        enabled && locked && foreground

    fun shouldLockOnStop(enabled: Boolean): Boolean = enabled
}
