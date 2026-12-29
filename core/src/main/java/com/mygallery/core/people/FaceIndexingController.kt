package com.mygallery.core.people

import kotlinx.coroutines.flow.StateFlow

/** Opt-in, on-device face indexing. Implementations must not upload faces or embeddings. */
interface FaceIndexingController {
    val enabled: StateFlow<Boolean>

    fun setEnabled(enabled: Boolean)

    /** Coalesces requests without cancelling work that is already running. */
    fun schedule()

    /** Disables opt-in, cancels queued work, and waits for an active worker before cache clearing. */
    suspend fun stop() {
        setEnabled(false)
    }
}
