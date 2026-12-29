package com.mygallery.feature.ui.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockPolicyTest {
    @Test
    fun lockedOrBackgroundedContentIsNeverExposed() {
        assertFalse(AppLockPolicy.canShowContent(enabled = true, locked = true, foreground = true))
        assertFalse(AppLockPolicy.canShowContent(enabled = true, locked = false, foreground = false))
        assertTrue(AppLockPolicy.canShowContent(enabled = true, locked = false, foreground = true))
        assertFalse(AppLockPolicy.canShowContent(enabled = false, locked = true, foreground = false))
    }

    @Test
    fun lateAuthenticationResultCannotUnlockBackgroundContent() {
        assertFalse(AppLockPolicy.authenticationResultUnlocks(true, true, false))
        assertFalse(AppLockPolicy.authenticationResultUnlocks(true, false, true))
        assertTrue(AppLockPolicy.authenticationResultUnlocks(true, true, true))
        assertFalse(AppLockPolicy.authenticationResultUnlocks(false, true, true))
    }

    @Test
    fun stoppingLocksOnlyWhenProtectionIsEnabled() {
        assertTrue(AppLockPolicy.shouldLockOnStop(enabled = true))
        assertFalse(AppLockPolicy.shouldLockOnStop(enabled = false))
    }
}
