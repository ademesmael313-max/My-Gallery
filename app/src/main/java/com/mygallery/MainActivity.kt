package com.mygallery

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.mygallery.core.theme.MyGalleryTheme
import com.mygallery.feature.ui.navigation.MyGalleryApp
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyGalleryTheme {
                MyGalleryApp()
            }
        }
    }
}
