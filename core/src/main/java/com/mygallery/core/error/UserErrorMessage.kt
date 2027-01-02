package com.mygallery.core.error

import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.INVALID_TELEGRAM_API_HASH_MESSAGE
import com.mygallery.core.tdlib.INVALID_TELEGRAM_API_ID_MESSAGE
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIALS_REJECTED_MESSAGE
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE
import com.mygallery.core.tdlib.TELEGRAM_CREDENTIAL_STORAGE_MESSAGE

/**
 * Allows only application-authored validation text to cross a UI/persistence boundary.
 *
 * Exception messages from TDLib, Room, Android, and I/O commonly contain local paths, account
 * details, or request payloads. They remain available to internal recovery logic, but are not
 * user-facing by default. Add a message here only when it is a fixed, non-sensitive string that
 * the application itself deliberately shows to the user.
 */
object UserErrorMessage {
    private val safeMessages = setOf(
        "Enter your phone number.",
        "Enter the authentication code.",
        "Enter your 2-step verification password.",
        "Some selected photos are no longer available. Refresh the selection and try again.",
        "No photos were found in that folder.",
        DOCUMENT_POSTING_PERMISSION_MESSAGE,
        "The selected folder is not readable.",
        "The selected file is unavailable.",
        "Backup record not found.",
        "A verified or duplicate backup cannot be sent again.",
        "Wait until the current backup attempt has stopped.",
        "The earlier attempt changed during reconciliation; check again.",
        "Local files can be removed only after upload verification.",
        "The original changed after upload; refusing cleanup.",
        "Unlock the locked folder before restoring this photo.",
        "Unlock the locked folder before changing its lock.",
        "Unlock the folder before editing this photo.",
        "Restore this photo before editing it.",
        "The original photo could not be downloaded.",
        "The edited copy must have a new ID and file.",
        "The photo is no longer available.",
        "Restore this photo before changing its capsule.",
        "Unlock the locked folder before changing its capsule.",
        "Enter a valid cache limit.",
        "The 30-day trash recovery period has elapsed.",
        "A channel message cannot be deleted for all users.",
        "Person name cannot be empty.",
        "Person does not exist.",
        INVALID_TELEGRAM_API_ID_MESSAGE,
        INVALID_TELEGRAM_API_HASH_MESSAGE,
        TELEGRAM_CREDENTIALS_REQUIRED_MESSAGE,
        TELEGRAM_CREDENTIALS_REJECTED_MESSAGE,
        TELEGRAM_CREDENTIAL_STORAGE_MESSAGE,
        "TDLib native library is missing or incompatible with this device ABI.",
        "TDLib native library could not be linked.",
        "Secure database storage is unavailable. Your existing data was not deleted.",
        "TDLib could not start. Check the local configuration and try again.",
        "TDLib returned an invalid JSON response.",
        "TDLib update loop stopped. Your local data was not deleted.",
        "TDLib database encryption could not be initialized. Your existing data was not deleted.",
        "TDLib request failed. Your local data was not deleted.",
        "TDLib native request failed. Your local data was not deleted.",
        "Channel sync could not be scheduled. Retry.",
        "The secure database session could not be unlocked.",
        "Too many requests. Try again later.",
        "TDLib could not complete this request. Try again.",
        "TDLib native sync failed. Cached photos remain available.",
        "TDLib is not ready. Retry channel sync.",
        "The channel join request was declined.",
    )

    fun from(error: Throwable, fallback: String): String = fromMessage(error.message, fallback)

    fun fromMessage(message: String?, fallback: String): String =
        message?.takeIf { it in safeMessages } ?: fallback
}
