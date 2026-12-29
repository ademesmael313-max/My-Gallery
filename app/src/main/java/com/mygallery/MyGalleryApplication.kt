package com.mygallery

import android.app.Application
import com.mygallery.core.tdlib.TdlibController
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MyGalleryApplication : Application() {
    @Inject
    lateinit var tdlibController: TdlibController

    override fun onCreate() {
        super.onCreate()
        // Start asynchronously; missing configuration or native code is shown as UI state.
        tdlibController.start()
    }

    override fun onTerminate() {
        // Primarily useful for instrumented tests; production processes are not terminated here.
        tdlibController.close()
        super.onTerminate()
    }
}
