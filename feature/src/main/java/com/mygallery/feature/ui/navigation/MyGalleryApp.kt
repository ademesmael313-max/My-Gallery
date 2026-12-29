@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.navigation

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute

@Composable
fun MyGalleryApp() {
    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        val navController = rememberNavController()

        NavHost(
            navController = navController,
            startDestination = GalleryRoute,
        ) {
            composable<GalleryRoute> {
                com.mygallery.feature.ui.gallery.GalleryScreen(
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@composable,
                    onOpenMedia = { mediaId ->
                        navController.navigate(DetailRoute(mediaId))
                    },
                )
            }
            composable<DetailRoute> { backStackEntry ->
                val route = backStackEntry.toRoute<DetailRoute>()
                com.mygallery.feature.ui.detail.DetailScreen(
                    mediaId = route.mediaId,
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@composable,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
