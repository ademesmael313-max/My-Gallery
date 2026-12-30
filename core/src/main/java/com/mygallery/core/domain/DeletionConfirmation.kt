package com.mygallery.core.domain

/** Fail-closed guard shared by every user-photo deletion boundary. */
object DeletionConfirmation {
    const val REQUIRED_MESSAGE: String =
        "Explicit confirmation is required before deleting a photo."

    fun requireConfirmed(confirmationGranted: Boolean) {
        require(confirmationGranted) { REQUIRED_MESSAGE }
    }
}
