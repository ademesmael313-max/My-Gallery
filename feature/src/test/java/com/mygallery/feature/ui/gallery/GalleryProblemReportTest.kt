package com.mygallery.feature.ui.gallery

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryProblemReportTest {
    @Test
    fun `report contains the description and explicit diagnostics`() {
        val report = buildGalleryProblemReport(
            description = "  The gallery is empty after signing in.  ",
            diagnostics = diagnostics(),
        )

        assertTrue(report.contains("The gallery is empty after signing in."))
        assertTrue(report.contains("App version: 1.2.3 (4)"))
        assertTrue(report.contains("Android: 15 (API 35)"))
        assertTrue(report.contains("Device: Test Phone"))
        assertTrue(report.contains("Supported ABIs: arm64-v8a, armeabi-v7a"))
        assertTrue(report.contains("Network: online"))
        assertTrue(report.contains("TDLib status: READY"))
        assertTrue(report.contains("Channel sync status: COMPLETE"))
        assertTrue(report.contains("Loaded gallery rows: 0"))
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
            ),
        )

        assertTrue(report.contains("Device: unknown"))
        assertTrue(report.contains("Supported ABIs: unknown"))
        assertTrue(report.contains("Network: offline"))
        assertTrue(report.contains("TDLib status: ERROR"))
        assertTrue(report.contains("Channel sync status: ERROR"))
        assertTrue(report.contains("Loaded gallery rows: 12"))
    }

    private fun diagnostics(
        device: String = "Test Phone",
        supportedAbis: String = "arm64-v8a, armeabi-v7a",
        isOnline: Boolean = true,
        tdlibStatus: String = "READY",
        syncStatus: String = "COMPLETE",
        itemCount: Int = 0,
    ) = GalleryProblemDiagnostics(
        appVersion = "1.2.3 (4)",
        androidVersion = "15 (API 35)",
        device = device,
        supportedAbis = supportedAbis,
        isOnline = isOnline,
        tdlibStatus = tdlibStatus,
        syncStatus = syncStatus,
        itemCount = itemCount,
    )
}
