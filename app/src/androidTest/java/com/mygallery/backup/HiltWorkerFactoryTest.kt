package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.mygallery.MyGalleryApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HiltWorkerFactoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val application = ApplicationProvider.getApplicationContext<MyGalleryApplication>()

    @Test
    fun everyHiltWorkerIsCreatedByHiltWorkerFactory() {
        assertSame(application.workerFactory, application.workManagerConfiguration.workerFactory)
        val factory = RecordingHiltWorkerFactory(application.workerFactory)

        assertWorkerCreated<ChannelSyncWorker>(factory)
        assertWorkerCreated<LibraryWorker>(factory)
        assertWorkerCreated<SmartIndexWorker>(factory)
        assertWorkerCreated<FaceIndexWorker>(factory)
        assertWorkerCreated<TrashWorker>(factory)

        assertEquals(
            listOf(
                ChannelSyncWorker::class.java.name,
                LibraryWorker::class.java.name,
                SmartIndexWorker::class.java.name,
                FaceIndexWorker::class.java.name,
                TrashWorker::class.java.name,
            ),
            factory.createdWorkerClasses,
        )
    }

    private inline fun <reified T : ListenableWorker> assertWorkerCreated(factory: WorkerFactory) {
        val worker = TestListenableWorkerBuilder.from(context, T::class.java)
            .setWorkerFactory(factory)
            .build()
        assertEquals(T::class.java, worker.javaClass)
    }
}

/** Prevents TestListenableWorkerBuilder's reflective fallback from hiding a missing Hilt binding. */
private class RecordingHiltWorkerFactory(
    private val delegate: HiltWorkerFactory,
) : WorkerFactory() {
    val createdWorkerClasses = mutableListOf<String>()

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker {
        createdWorkerClasses += workerClassName
        return checkNotNull(delegate.createWorker(appContext, workerClassName, workerParameters)) {
            "HiltWorkerFactory returned null for $workerClassName"
        }
    }
}
