@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.navigation

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.ui.login.LoginScreen

@Composable
fun MyGalleryApp() {
    val appViewModel: AppViewModel = hiltViewModel()
    val tdlibState by appViewModel.state.collectAsStateWithLifecycle()
    val startDestination = if (requiresLogin(tdlibState.status)) LoginRoute else GalleryRoute

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        // Recreate only when the top-level auth destination changes. Auth substeps stay in
        // the same login route and animate inside LoginScreen instead of resetting navigation.
        key(startDestination) {
            val navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = startDestination,
            ) {
                composable<LoginRoute> {
                    LoginScreen()
                }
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
}

private fun requiresLogin(status: TdlibStatus): Boolean = when (status) {
    TdlibStatus.WAITING_FOR_PHONE_NUMBER,
    TdlibStatus.WAITING_FOR_CODE,
    TdlibStatus.WAITING_FOR_PASSWORD,
    TdlibStatus.AUTHENTICATING,
    TdlibStatus.CLOSED,
    -> true
    else -> false
}
