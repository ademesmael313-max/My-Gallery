package com.mygallery

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.mygallery.backup.BackupManager
import com.mygallery.backup.FaceIndexingManager
import com.mygallery.backup.Phase5WorkScheduler
import com.mygallery.backup.disableAutomaticTrashCleanup
import com.mygallery.core.tdlib.TdlibController
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MyGalleryApplication : Application(), Configuration.Provider {
    @Inject
    lateinit var tdlibController: TdlibController

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var phase5WorkScheduler: Phase5WorkScheduler

    @Inject
    lateinit var backupManager: BackupManager

    @Inject
    lateinit var faceIndexingManager: FaceIndexingManager

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        // Start asynchronously; missing configuration or native code is shown as UI state.
        tdlibController.start()
        phase5WorkScheduler.scheduleSmartIndex()
        faceIndexingManager.schedule()
        backupManager.restoreAfterRestart()
        disableAutomaticTrashCleanup(this)
    }

    override fun onTerminate() {
        // Primarily useful for instrumented tests; production processes are not terminated here.
        tdlibController.close()
        super.onTerminate()
    }
}
