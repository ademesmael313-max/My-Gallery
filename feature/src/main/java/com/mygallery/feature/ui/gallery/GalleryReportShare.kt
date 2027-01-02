package com.mygallery.feature.ui.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.mygallery.feature.R

/** Captures only metadata that is useful for a user-initiated gallery problem report. */
fun galleryProblemDiagnostics(
    context: Context,
    state: GalleryUiState,
    itemCount: Int,
): GalleryProblemDiagnostics = GalleryProblemDiagnostics(
    appVersion = appVersion(context),
    androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    supportedAbis = Build.SUPPORTED_ABIS.joinToString(),
    isOnline = state.isOnline,
    tdlibStatus = state.tdlib.status.name,
    syncStatus = state.sync.status.name,
    itemCount = itemCount,
    syncWorkerState = state.sync.workerState,
    lastSyncError = state.sync.lastError,
    indexedCount = state.sync.indexedCount,
)

/** Opens the system share sheet so the user chooses the recipient and receiving app. */
fun shareGalleryProblemReport(
    context: Context,
    description: String,
    diagnostics: GalleryProblemDiagnostics,
) {
    val report = buildGalleryProblemReport(description, diagnostics)
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.report_problem_title))
        putExtra(Intent.EXTRA_TEXT, report)
    }
    val chooser = Intent.createChooser(
        sendIntent,
        context.getString(R.string.report_share_title),
    )
    val activity = context.findActivity()
    if (activity != null) {
        activity.startActivity(chooser)
    } else {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}

@Suppress("DEPRECATION")
private fun appVersion(context: Context): String {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return "${info.versionName ?: "unknown"} (${PackageInfoCompat.getLongVersionCode(info)})"
}

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
