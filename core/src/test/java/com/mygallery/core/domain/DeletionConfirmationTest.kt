package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletionConfirmationTest {
    @Test
    fun `unconfirmed deletion is rejected and confirmed deletion is allowed`() {
        var rejected = false
        try {
            DeletionConfirmation.requireConfirmed(false)
        } catch (error: IllegalArgumentException) {
            rejected = true
            assertEquals(DeletionConfirmation.REQUIRED_MESSAGE, error.message)
        }

        assertTrue(rejected)
        DeletionConfirmation.requireConfirmed(true)
    }
}
