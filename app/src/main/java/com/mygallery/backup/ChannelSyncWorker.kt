package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import com.mygallery.tdlib.AndroidTdlibController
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
        return try {
            controller.start()
            // Application.onCreate also starts the controller. Wait for its authorized client;
            // calling reconcileChannel immediately can otherwise race asynchronous initialization.
            withTimeoutOrNull(READY_TIMEOUT_MS) {
                while (!controller.isReady) delay(100L)
            }
            if (!controller.isReady) {
                if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
            } else {
                controller.reconcileChannel()
                Result.success()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
        } catch (error: LinkageError) {
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        const val READY_TIMEOUT_MS = 15_000L
    }
}
