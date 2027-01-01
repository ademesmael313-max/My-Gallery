package com.mygallery.core.error

import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.INVALID_TELEGRAM_API_ID_MESSAGE
import org.junit.Assert.assertEquals
import org.junit.Test

class UserErrorMessageTest {
    @Test
    fun fixedApplicationValidationCanBeShown() {
        assertEquals(
            "Enter your phone number.",
            UserErrorMessage.from(IllegalArgumentException("Enter your phone number."), "Cloud request failed."),
        )
    }

    @Test
    fun postingPermissionGuidanceCanBeShown() {
        assertEquals(
            DOCUMENT_POSTING_PERMISSION_MESSAGE,
            UserErrorMessage.from(SecurityException(DOCUMENT_POSTING_PERMISSION_MESSAGE), "Backup failed."),
        )
    }

    @Test
    fun deletionPermissionErrorCanBeShown() {
        assertEquals(
            "A channel message cannot be deleted for all users.",
            UserErrorMessage.from(
                SecurityException("A channel message cannot be deleted for all users."),
                "Channel deletion failed. The local record was kept.",
            ),
        )
    }

    @Test
    fun telegramCredentialValidationCanBeShownWithoutExposingInput() {
        assertEquals(
            INVALID_TELEGRAM_API_ID_MESSAGE,
            UserErrorMessage.from(
                IllegalArgumentException(INVALID_TELEGRAM_API_ID_MESSAGE),
                "Cloud request failed.",
            ),
        )
    }

    @Test
    fun nativeAndFilesystemDetailsAreNeverExposed() {
        val fallback = "The request could not be completed."
        assertEquals(
            fallback,
            UserErrorMessage.from(
                IllegalStateException("Failed to open /data/user/0/com.mygallery/files/private.jpg"),
                fallback,
            ),
        )
        assertEquals(
            fallback,
            UserErrorMessage.from(
                IllegalStateException("TDLib authentication failed for +15551234567"),
                fallback,
            ),
        )
        assertEquals(fallback, UserErrorMessage.fromMessage(null, fallback))
    }
}
