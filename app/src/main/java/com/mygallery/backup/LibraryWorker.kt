package com.mygallery.backup

import android.content.Context
import android.net.Uri
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mygallery.core.domain.SMART_INDEX_MAX_ATTEMPTS
import com.mygallery.core.domain.smartIndexRetryDelay
import com.mygallery.core.domain.shouldAttemptSmartIndex
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.MediaItemEntity
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@HiltWorker
class LibraryWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val backupManager: BackupManager,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        val shouldRetry = backupManager.processPending() && !backupManager.isPaused
        if (!shouldRetry) return Result.success()
        // Ordinary queue drainage is not limited. Transient failures get a bounded number of
        // attempts; the durable row remains available for manual retry or application restart.
        if (!backupManager.lastRunHadRetryableFailure ||
            runAttemptCount < MAX_BACKUP_RETRY_ATTEMPTS - 1
        ) {
            return Result.retry()
        }
        return Result.failure()
    }

    private companion object {
        const val MAX_BACKUP_RETRY_ATTEMPTS = 5
    }
}

@HiltWorker
class SmartIndexWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val smartIndexer: SmartIndexer,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        if (!isCharging() && !smartIndexer.hasSmartIndexWork()) return Result.success()
        while (isCharging()) {
            if (smartIndexer.indexPending() == 0) break
        }
        // PENDING/INDEXING work and retryable FAILED rows remain durable. WorkManager backoff
        // retries them without restarting the whole library or requiring a network connection.
        return if (smartIndexer.hasSmartIndexWork()) Result.retry() else Result.success()
    }

    private fun isCharging(): Boolean {
        val status = applicationContext.registerReceiver(
            null,
            android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
        )
        return status?.getIntExtra(
            android.os.BatteryManager.EXTRA_STATUS,
            android.os.BatteryManager.BATTERY_STATUS_UNKNOWN,
        ) == android.os.BatteryManager.BATTERY_STATUS_CHARGING
    }
}

@Singleton
class SmartIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaDao: MediaDao,
) {
    /** Processes one due batch; the worker schedules backoff when more durable work remains. */
    suspend fun indexPending(now: Long = System.currentTimeMillis()): Int {
        mediaDao.recoverInterruptedSmartIndexes(SMART_INDEX_MAX_ATTEMPTS)
        val candidates = mediaDao.smartIndexCandidates(
            limit = 50,
            maxAttempts = SMART_INDEX_MAX_ATTEMPTS,
        )
        val due = candidates.filter { item ->
            shouldAttemptSmartIndex(
                status = item.smartStatus,
                attempts = item.smartAttempts,
                nextAttemptAt = item.smartNextAttemptAt,
                now = now,
            )
        }
        var processed = 0
        for (item in due) {
            val path = item.localPath ?: continue
            val file = File(path)
            val attemptedAt = now
            processed++
            mediaDao.markSmartIndexRunning(item.id)
            val attempts = item.smartAttempts + 1
            if (!file.isFile) {
                // Missing files use durable backoff too: a later download or retry can resume them.
                fail(item, attempts, attemptedAt, "Local photo is unavailable; retry after download.")
                continue
            }

            try {
                val image = InputImage.fromFilePath(context, Uri.fromFile(file))
                val labels = recognizeLabels(image)
                val text = recognizeText(image)
                mediaDao.completeSmartIndex(
                    id = item.id,
                    labels = labels,
                    text = text,
                    indexedAt = attemptedAt,
                )
            } catch (error: TimeoutCancellationException) {
                fail(item, attempts, attemptedAt, "ML indexing timed out.")
            } catch (error: CancellationException) {
                // Leave INDEXING durable so the next worker resumes this exact item.
                throw error
            } catch (error: Exception) {
                fail(
                    item,
                    attempts,
                    attemptedAt,
                    UserErrorMessage.from(error, "ML indexing failed."),
                )
            }
        }
        return processed
    }

    suspend fun hasSmartIndexWork(): Boolean =
        mediaDao.hasSmartIndexWork(SMART_INDEX_MAX_ATTEMPTS)

    private suspend fun recognizeLabels(image: InputImage): String {
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
        return try {
            withTimeout(20_000L) { labeler.process(image).await() }
                .joinToString("\n") { label ->
                    label.text + " " + "%.1f".format(label.confidence)
                }
        } finally {
            labeler.close()
        }
    }

    private suspend fun recognizeText(image: InputImage): String {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            withTimeout(20_000L) { recognizer.process(image).await() }.text
        } finally {
            recognizer.close()
        }
    }

    private suspend fun fail(
        item: MediaItemEntity,
        attempts: Int,
        attemptedAt: Long,
        error: String,
    ) {
        val status = if (attempts >= SMART_INDEX_MAX_ATTEMPTS) "SKIPPED" else "FAILED"
        mediaDao.updateSmartIndexFailure(
            id = item.id,
            status = status,
            labels = item.smartLabels,
            text = item.smartText,
            indexedAt = item.smartIndexedAt,
            nextAttemptAt = if (status == "FAILED") {
                attemptedAt + smartIndexRetryDelay(attempts)
            } else {
                0L
            },
            error = error.take(500),
        )
    }
}

@Singleton
class Phase5WorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scheduleJob: Job? = null

    @Synchronized
    fun scheduleSmartIndex() {
        // Coalesce history-page/live-message bursts without cancelling an active worker. KEEP
        // retains unfinished work (whose fresh DAO queries pick up new rows); after it finishes,
        // a later call can enqueue a new sequence.
        scheduleJob?.cancel()
        scheduleJob = scope.launch {
            delay(1_500L)
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .build()
            val request = OneTimeWorkRequestBuilder<SmartIndexWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                SMART_INDEX_WORK,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }

    private companion object {
        const val SMART_INDEX_WORK = "charging-smart-index"
    }
}
