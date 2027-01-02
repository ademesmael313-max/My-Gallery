package com.mygallery.feature.ui.gallery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryProblemReportTest {
    @Test
    fun `report contains the description and explicit diagnostics`() {
        val report = buildGalleryProblemReport(
            description = "  The gallery is empty after signing in.  ",
            diagnostics = diagnostics(
                syncWorkerState = "FAILED",
                lastSyncError = "The channel join request was declined.",
                indexedCount = 7,
            ),
        )

        assertTrue(report.contains("The gallery is empty after signing in."))
        assertTrue(report.contains("App version: 1.2.3 (4)"))
        assertTrue(report.contains("Android: 15 (API 35)"))
        assertTrue(report.contains("Device: Test Phone"))
        assertTrue(report.contains("Supported ABIs: arm64-v8a, armeabi-v7a"))
        assertTrue(report.contains("Network: online"))
        assertTrue(report.contains("TDLib status: READY"))
        assertTrue(report.contains("Channel sync status: COMPLETE"))
        assertTrue(report.contains("Sync worker state: FAILED"))
        assertTrue(report.contains("Last sync error: The channel join request was declined."))
        assertTrue(report.contains("Indexed count: 7"))
        assertTrue(report.contains("Loaded gallery rows: 0"))
    }

    @Test
    fun `unapproved sync error details are not shared`() {
        val report = buildGalleryProblemReport(
            description = "Sync failed",
            diagnostics = diagnostics(
                lastSyncError = "Failed to open /data/user/0/private.jpg for +15551234567",
            ),
        )

        assertTrue(report.contains("Last sync error: Channel sync failed. Retry."))
        assertFalse(report.contains("/data/"))
        assertFalse(report.contains("+15551234567"))
    }

    @Test
    fun `blank description is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            buildGalleryProblemReport("  ", diagnostics())
        }
    }

    @Test
    fun `offline and empty metadata are represented safely`() {
        val report = buildGalleryProblemReport(
            description = "No photos",
            diagnostics = diagnostics(
                device = "",
                supportedAbis = "",
                isOnline = false,
                tdlibStatus = "ERROR",
                syncStatus = "ERROR",
                itemCount = 12,
                syncWorkerState = "",
                lastSyncError = "",
                indexedCount = 3,
            ),
        )

        assertTrue(report.contains("Device: unknown"))
        assertTrue(report.contains("Supported ABIs: unknown"))
        assertTrue(report.contains("Network: offline"))
        assertTrue(report.contains("TDLib status: ERROR"))
        assertTrue(report.contains("Channel sync status: ERROR"))
        assertTrue(report.contains("Sync worker state: unknown"))
        assertTrue(report.contains("Last sync error: none"))
        assertTrue(report.contains("Indexed count: 3"))
        assertTrue(report.contains("Loaded gallery rows: 12"))
    }

    private fun diagnostics(
        device: String = "Test Phone",
        supportedAbis: String = "arm64-v8a, armeabi-v7a",
        isOnline: Boolean = true,
        tdlibStatus: String = "READY",
        syncStatus: String = "COMPLETE",
        itemCount: Int = 0,
        syncWorkerState: String = "UNKNOWN",
        lastSyncError: String? = null,
        indexedCount: Int = 0,
    ) = GalleryProblemDiagnostics(
        appVersion = "1.2.3 (4)",
        androidVersion = "15 (API 35)",
        device = device,
        supportedAbis = supportedAbis,
        isOnline = isOnline,
        tdlibStatus = tdlibStatus,
        syncStatus = syncStatus,
        itemCount = itemCount,
        syncWorkerState = syncWorkerState,
        lastSyncError = lastSyncError,
        indexedCount = indexedCount,
    )
}
