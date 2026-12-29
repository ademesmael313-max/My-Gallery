package com.mygallery.core.people

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

/** Installs a reviewed TFLite artifact and its provenance certificate into app-private storage. */
interface FaceModelController {
    val ready: StateFlow<Boolean>

    /** Returns null on success, or a safe error message. No network request is made. */
    suspend fun install(modelUri: Uri, provenanceUri: Uri): String?
}
