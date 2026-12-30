package com.mygallery

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.mygallery.core.theme.MyGalleryTheme
import com.mygallery.feature.ui.navigation.MyGalleryApp
import com.mygallery.feature.ui.security.AppLockGate
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Do not include gallery pixels in screenshots or recent-app snapshots.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()
        setContent {
            MyGalleryTheme {
                AppLockGate(enabled = BuildConfig.APP_LOCK_ENABLED) {
                    MyGalleryApp()
                }
            }
        }
    }
}
