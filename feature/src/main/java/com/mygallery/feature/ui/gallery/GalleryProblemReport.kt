package com.mygallery.feature.ui.gallery

import com.mygallery.core.error.UserErrorMessage

/** Device and connection metadata included only when the user explicitly shares a report. */
data class GalleryProblemDiagnostics(
    val appVersion: String,
    val androidVersion: String,
    val device: String,
    val supportedAbis: String,
    val isOnline: Boolean,
    val tdlibStatus: String,
    val syncStatus: String,
    val itemCount: Int,
    val syncWorkerState: String = "UNKNOWN",
    val lastSyncError: String? = null,
    val indexedCount: Int = 0,
)

/**
 * Builds a report from explicit values. The automatic diagnostic fields deliberately exclude raw
 * TDLib responses, credentials, chat IDs, media IDs, local paths, and logcat output.
 */
fun buildGalleryProblemReport(
    description: String,
    diagnostics: GalleryProblemDiagnostics,
): String {
    val trimmedDescription = description.trim()
    require(trimmedDescription.isNotEmpty()) { "Describe the problem before sharing." }
    return buildString {
        append("My Gallery problem report\n\n")
        append("Description:\n")
        append(trimmedDescription)
        append("\n\nDiagnostics:\n")
        append("App version: ").append(diagnostics.appVersion).append('\n')
        append("Android: ").append(diagnostics.androidVersion).append('\n')
        append("Device: ").append(diagnostics.device.ifBlank { "unknown" }).append('\n')
        append("Supported ABIs: ")
            .append(diagnostics.supportedAbis.ifBlank { "unknown" })
            .append('\n')
        append("Network: ").append(if (diagnostics.isOnline) "online" else "offline").append('\n')
        append("TDLib status: ").append(diagnostics.tdlibStatus).append('\n')
        append("Channel sync status: ").append(diagnostics.syncStatus).append('\n')
        append("Sync worker state: ")
            .append(diagnostics.syncWorkerState.ifBlank { "unknown" })
            .append('\n')
        append("Last sync error: ")
            .append(
                diagnostics.lastSyncError
                    ?.takeIf { it.isNotBlank() }
                    ?.let { UserErrorMessage.fromMessage(it, "Channel sync failed. Retry.") }
                    ?: "none",
            )
            .append('\n')
        append("Indexed count: ").append(diagnostics.indexedCount).append('\n')
        append("Loaded gallery rows: ").append(diagnostics.itemCount).append('\n')
    }
}
