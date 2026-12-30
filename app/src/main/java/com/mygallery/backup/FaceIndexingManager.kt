package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mygallery.core.people.FaceIndexingController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FaceIndexingManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val faceIndexer: FaceIndexer,
    private val modelStore: FaceModelStore,
) : FaceIndexingController {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val mutableEnabled = MutableStateFlow(preferences.getBoolean(KEY_ENABLED, false))
    override val enabled: StateFlow<Boolean> = mutableEnabled.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMonitor = Any()
    private var activeWorkers = 0
    private var stopping = false

    init {
        scope.launch { modelStore.refresh() }
    }

    override fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
        synchronized(workerMonitor) {
            stopping = !enabled
            mutableEnabled.value = enabled
        }
        if (enabled) {
            schedule()
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(FACE_INDEX_WORK)
        }
    }

    override fun schedule() {
        if (!schedulingAllowed()) return
        scope.launch {
            if (!modelStore.ready.value) modelStore.refresh()
            if (!schedulingAllowed() || !modelStore.ready.value) return@launch
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()
            val request = OneTimeWorkRequestBuilder<FaceIndexWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            enqueueRequest(request)
        }
    }

    /** Prevents a worker from starting after cancellation and waits for one already in flight. */
    override suspend fun stop() {
        setEnabled(false)
        withTimeout(STOP_TIMEOUT_MS) {
            while (synchronized(workerMonitor) { activeWorkers } > 0) delay(50L)
        }
    }

    suspend fun indexPending(): Int =
        if (schedulingAllowed()) faceIndexer.indexPending() else 0

    suspend fun hasFaceIndexWork(): Boolean =
        schedulingAllowed() && faceIndexer.hasFaceIndexWork()

    suspend fun nextFaceIndexRetryDelay(): Long? =
        if (schedulingAllowed()) faceIndexer.nextFaceIndexRetryDelay() else null

    /** Appends a delayed follow-up without holding a CoroutineWorker open during backoff. */
    fun scheduleRetry(delayMillis: Long) {
        require(delayMillis > 0L)
        if (!schedulingAllowed()) return
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<FaceIndexWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()
        enqueueRequest(request)
    }

    private fun enqueueRequest(request: OneTimeWorkRequest) {
        synchronized(workerMonitor) {
            if (!schedulingAllowed()) return
            // Replace a pending backoff when a fresh trigger arrives with no active worker;
            // append only when an active worker can still pick up the new durable rows.
            val policy = if (activeWorkers > 0) {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            } else {
                ExistingWorkPolicy.REPLACE
            }
            WorkManager.getInstance(context).enqueueUniqueWork(
                FACE_INDEX_WORK,
                policy,
                request,
            )
        }
    }

    /** Returns false when logout/opt-out won the race with worker startup. */
    internal fun workerStarted(): Boolean = synchronized(workerMonitor) {
        if (stopping || !mutableEnabled.value) {
            false
        } else {
            activeWorkers++
            true
        }
    }

    internal fun workerFinished() {
        synchronized(workerMonitor) {
            check(activeWorkers > 0) { "Face worker accounting underflow." }
            activeWorkers--
        }
    }

    private fun schedulingAllowed(): Boolean = synchronized(workerMonitor) {
        !stopping && mutableEnabled.value
    }

    private companion object {
        const val PREFERENCES = "face_indexing_preferences"
        const val KEY_ENABLED = "enabled"
        const val FACE_INDEX_WORK = "opt-in-face-indexing"
        const val STOP_TIMEOUT_MS = 35_000L
    }
}

@HiltWorker
class FaceIndexWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val manager: FaceIndexingManager,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        if (!manager.workerStarted()) return Result.success()
        return try {
            if (!manager.enabled.value) {
                Result.success()
            } else {
                while (manager.enabled.value && manager.indexPending() > 0) {
                    // Each batch persists its own state; a later worker picks up remaining items.
                }
                when {
                    !manager.enabled.value -> Result.success()
                    else -> {
                        val retryDelay = manager.nextFaceIndexRetryDelay()
                        when {
                            retryDelay != null -> {
                                // Do not turn a future durable backoff into an immediate retry loop.
                                manager.scheduleRetry(retryDelay)
                                Result.success()
                            }
                            manager.hasFaceIndexWork() -> Result.retry()
                            else -> Result.success()
                        }
                    }
                }
            }
        } finally {
            manager.workerFinished()
        }
    }
}
