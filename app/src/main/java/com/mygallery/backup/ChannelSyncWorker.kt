package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.mygallery.tdlib.AndroidTdlibController
import com.mygallery.tdlib.logGallerySync
import com.mygallery.tdlib.reportChannelSyncError
import com.mygallery.tdlib.updateChannelSyncWorkerState
import com.mygallery.tdlib.userMessage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Durable entry point for full channel reconciliation after process death. */
@HiltWorker
class ChannelSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val controller: AndroidTdlibController,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        controller.updateChannelSyncWorkerState("RUNNING")
        logGallerySync("RUNNING")
        return try {
            controller.start()
            // Application.onCreate also starts the controller. Wait for its authorized client;
            // calling reconcileChannel immediately can otherwise race asynchronous initialization.
            withTimeoutOrNull(READY_TIMEOUT_MS) {
                while (!controller.isReady) delay(100L)
            }
            if (!controller.isReady) {
                val retry = runAttemptCount < MAX_ATTEMPTS
                val state = if (retry) "RETRYING" else "FAILED"
                controller.reportChannelSyncError(
                    "TDLib is not ready. Retry channel sync.",
                    state,
                )
                logGallerySync(state)
                if (retry) Result.retry() else Result.failure()
            } else {
                controller.reconcileChannel()
                controller.updateChannelSyncWorkerState("SUCCEEDED")
                logGallerySync("SUCCEEDED")
                Result.success()
            }
        } catch (error: CancellationException) {
            // Cancellation is not a sync failure. Reconciliation owns the IDLE/CANCELLED state;
            // logout and close paths may instead reset the whole state.
            controller.updateChannelSyncWorkerState("CANCELLED")
            logGallerySync("CANCELLED", error)
            throw error
        } catch (error: Exception) {
            val retry = runAttemptCount < MAX_ATTEMPTS
            val state = if (retry) "RETRYING" else "FAILED"
            controller.reportChannelSyncError(error.userMessage(), state)
            logGallerySync(state, error)
            if (retry) Result.retry() else Result.failure()
        } catch (error: LinkageError) {
            val retry = runAttemptCount < MAX_ATTEMPTS
            val state = if (retry) "RETRYING" else "FAILED"
            controller.reportChannelSyncError(
                "TDLib native sync failed. Cached photos remain available.",
                state,
            )
            logGallerySync(state, error)
            if (retry) Result.retry() else Result.failure()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        const val READY_TIMEOUT_MS = 15_000L
    }
}
