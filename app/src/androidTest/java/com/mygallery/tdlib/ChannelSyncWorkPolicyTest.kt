package com.mygallery.tdlib

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.ListenableWorker.Result
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ChannelSyncWorkPolicyTest {
    private lateinit var context: Context
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val configuration = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(SyncTestWorkerFactory())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
        workManager = WorkManager.getInstance(context)
        // Do not cancel application backup, face-indexing, or other work on a real device.
        runBlocking { workManager.cancelUniqueWork(TEST_SYNC_WORK).await() }
    }

    @After
    fun tearDown() {
        if (::workManager.isInitialized) {
            runBlocking { workManager.cancelUniqueWork(TEST_SYNC_WORK).await() }
        }
    }

    @Test
    fun newSyncRunsAfterEarlierFailure() {
        runBlocking {
            val failed = OneTimeWorkRequestBuilder<FailingSyncWorker>().build()
            workManager.enqueueUniqueWork(
                TEST_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                failed,
            ).await()
            awaitState(failed.id, WorkInfo.State.FAILED)

            val replacement = OneTimeWorkRequestBuilder<SuccessfulSyncWorker>().build()
            workManager.enqueueUniqueWork(
                TEST_SYNC_WORK,
                // The production constant is covered by ChannelSyncPolicyContractTest. Using the
                // public enum here avoids relying on androidTest's separate Kotlin module visibility.
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                replacement,
            ).await()
            awaitState(replacement.id, WorkInfo.State.SUCCEEDED)
        }
    }

    @Test
    fun newSyncRunsAfterEarlierCancellation() {
        runBlocking {
            val cancelled = OneTimeWorkRequestBuilder<SuccessfulSyncWorker>()
                .setInitialDelay(1, TimeUnit.DAYS)
                .build()
            workManager.enqueueUniqueWork(
                TEST_SYNC_WORK,
                ExistingWorkPolicy.REPLACE,
                cancelled,
            ).await()
            workManager.cancelUniqueWork(TEST_SYNC_WORK).await()
            awaitState(cancelled.id, WorkInfo.State.CANCELLED)

            val replacement = OneTimeWorkRequestBuilder<SuccessfulSyncWorker>().build()
            workManager.enqueueUniqueWork(
                TEST_SYNC_WORK,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                replacement,
            ).await()
            awaitState(replacement.id, WorkInfo.State.SUCCEEDED)
        }
    }

    private suspend fun awaitState(id: UUID, expected: WorkInfo.State) {
        val actual = withTimeout(5_000L) {
            workManager.getWorkInfoByIdFlow(id)
                .first { it?.state == expected }
                ?.state
        }
        assertEquals(expected, actual)
    }

    private companion object {
        const val TEST_SYNC_WORK = "channel-sync-policy-test"
    }
}

private class SyncTestWorkerFactory : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        FailingSyncWorker::class.java.name -> FailingSyncWorker(appContext, workerParameters)
        SuccessfulSyncWorker::class.java.name -> SuccessfulSyncWorker(appContext, workerParameters)
        else -> null
    }
}

private class FailingSyncWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result = Result.failure()
}

private class SuccessfulSyncWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result = Result.success()
}
