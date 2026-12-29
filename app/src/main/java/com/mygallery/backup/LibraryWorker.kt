package com.mygallery.backup

import android.content.Context
import android.net.Uri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Result
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.label.imagelabeling.ImageLabeling
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
        while (isCharging()) {
            if (smartIndexer.indexPending() == 0) break
        }
        return Result.success()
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
    private val mediaDao: com.mygallery.data.local.MediaDao,
) {
    suspend fun indexPending(): Int {
        var processed = 0
        for (item in mediaDao.pendingSmartItems(limit = 20)) {
            val path = item.localPath ?: continue
            val file = File(path)
            if (!file.isFile) continue
            processed++
            try {
                val image = InputImage.fromFilePath(context, Uri.fromFile(file))
                val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
                val labels = try {
                    withTimeout(20_000L) { labeler.process(image).await() }
                } finally {
                    labeler.close()
                }
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val text = try {
                    withTimeout(20_000L) { recognizer.process(image).await() }
                } finally {
                    recognizer.close()
                }
                mediaDao.updateSmartIndex(
                    id = item.id,
                    status = "INDEXED",
                    labels = labels.joinToString("\n") { label ->
                        label.text + " " + "%.1f".format(label.confidence)
                    },
                    text = text.text,
                    indexedAt = System.currentTimeMillis(),
                )
            } catch (error: TimeoutCancellationException) {
                // A model timeout is a per-photo failure, not a reason to cancel the whole worker.
                mediaDao.updateSmartIndex(
                    id = item.id,
                    status = "FAILED",
                    labels = item.smartLabels,
                    text = item.smartText,
                    indexedAt = System.currentTimeMillis(),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A corrupt image or unavailable model must not prevent other photos indexing.
                mediaDao.updateSmartIndex(
                    id = item.id,
                    status = "FAILED",
                    labels = item.smartLabels,
                    text = item.smartText,
                    indexedAt = System.currentTimeMillis(),
                )
            }
        }
        return processed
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
        // Coalesce history-page/live-message bursts. The final request replaces any stale queued
        // request and the worker drains all currently pending rows while charging.
        scheduleJob?.cancel()
        scheduleJob = scope.launch {
            delay(1_500L)
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .build()
            val request = OneTimeWorkRequestBuilder<SmartIndexWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                SMART_INDEX_WORK,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    private companion object {
        const val SMART_INDEX_WORK = "charging-smart-index"
    }
}
