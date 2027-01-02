@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.ui.detail.rememberAnimationsEnabled
import com.mygallery.feature.ui.login.ConnectionSetupScreen
import com.mygallery.feature.ui.login.LoginScreen

@Composable
fun MyGalleryApp() {
    val appViewModel: AppViewModel = hiltViewModel()
    val tdlibState by appViewModel.state.collectAsStateWithLifecycle()
    val animationsEnabled = rememberAnimationsEnabled()
    val loginRequired = requiresLogin(tdlibState.status)
    val wasLoginDestination = remember { mutableStateOf(loginRequired) }
    val showLogin = when (tdlibState.status) {
        // READY always enters the gallery, allowing the outgoing login success animation.
        TdlibStatus.READY -> false
        // Keep an active login error visible, but do not hide a gallery's cached content when
        // a background TDLib error occurs while the gallery is already displayed.
        TdlibStatus.ERROR -> wasLoginDestination.value
        else -> loginRequired || wasLoginDestination.value
    }
    LaunchedEffect(showLogin) {
        wasLoginDestination.value = showLogin
    }
    val startDestination = if (showLogin) LoginRoute else GalleryRoute

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        // Auth substeps stay in the same login route. At the top-level destination change,
        // keep the outgoing login composed during a short fade so its success icon can hand
        // off visually to the gallery without delaying the destination switch.
        AnimatedContent(
            targetState = startDestination,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (animationsEnabled) {
                    fadeIn(animationSpec = tween(durationMillis = 360)) togetherWith
                        fadeOut(animationSpec = tween(durationMillis = 360))
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
            },
            label = "Authentication destination",
        ) { destination ->
            key(destination) {
                val navController = rememberNavController()
                NavHost(
                    navController = navController,
                    startDestination = destination,
                ) {
                    composable<LoginRoute> {
                        if (tdlibState.status == TdlibStatus.WAITING_FOR_API_CREDENTIALS) {
                            ConnectionSetupScreen()
                        } else {
                            LoginScreen()
                        }
                    }
                    composable<GalleryRoute> {
                        AdaptiveGalleryNavigation(
                            sharedTransitionScope = this@SharedTransitionLayout,
                        )
                    }
                }
            }
        }
    }
}

private fun requiresLogin(status: TdlibStatus): Boolean = when (status) {
    TdlibStatus.WAITING_FOR_API_CREDENTIALS,
    TdlibStatus.WAITING_FOR_PHONE_NUMBER,
    TdlibStatus.WAITING_FOR_CODE,
    TdlibStatus.WAITING_FOR_PASSWORD,
    TdlibStatus.AUTHENTICATING,
    TdlibStatus.CLOSED,
    -> true
    else -> false
}
